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
import java.util.function.Function;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.collision.CollisionProvider;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchBox;
import willow.train.hexie.base.space.payload.WorkbenchScene;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Z9 Model Workbench ("忘了") pure-Java hierarchical scene graph, cross-block collision boxes
 * (fed directly into Z0 {@link CollisionProvider}), smoothstep door keyframes (consumed by Z4),
 * and 4-format model import pipeline ({@code .bbmodel}, {@code .obj}, {@code .json}, {@code .glb/.gltf}).
 */
public final class WorkbenchModels {
    private WorkbenchModels() {}

    public enum NodeType {
        STATIC("static"),
        DOOR("door"),
        COUPLER("coupler");

        private final String id;
        NodeType(String id) { this.id = id; }
        public String id() { return id; }

        public static NodeType fromId(String id) {
            if (id != null) {
                for (NodeType t : values()) {
                    if (t.id.equalsIgnoreCase(id)) return t;
                }
            }
            return STATIC;
        }

        public NodeType next() {
            NodeType[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    /** Emissive lamp role tag for any Model Workbench group or leaf node (inherited by descendants unless overridden). */
    public enum LampMode {
        OFF("off", "关"),
        ALWAYS("always", "常亮"),
        HEADLIGHT("headlight", "前照灯"),
        TAILLIGHT("taillight", "尾灯");

        private final String id;
        private final String label;

        LampMode(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public String id() { return id; }
        public String label() { return label; }

        public LampMode next() {
            LampMode[] all = values();
            return all[(ordinal() + 1) % all.length];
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
            intensity = Float.isFinite(intensity)
                    ? Math.max(MIN_INTENSITY, Math.min(MAX_INTENSITY, intensity))
                    : DEFAULT_INTENSITY;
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

        public long signature() {
            long h = 17L;
            h = h * 31L + mode.ordinal();
            h = h * 31L + Float.floatToIntBits(intensity);
            return h;
        }
    }

    /**
     * Coupler specification for top-level {@link NodeType#COUPLER} roots.
     * Coordinates {@code pivot} (车钩轴) and {@code contact} (接触面) live in anchor-center local space.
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
            facing = AnchorTag.normalizeHorizontal(facing);
            pivotX = clampCoord(pivotX, 0f);
            pivotY = clampCoord(pivotY, 0.5f);
            pivotZ = clampCoord(pivotZ, 0f);
            contactX = clampCoord(contactX, 0f);
            contactY = clampCoord(contactY, 0.5f);
            contactZ = clampCoord(contactZ, -0.75f);
            maxExtension = Float.isFinite(maxExtension)
                    ? Math.max(0f, Math.min(MAX_EXTENSION_LIMIT, maxExtension))
                    : DEFAULT_MAX_EXTENSION;
        }

        public static String canonicalizeModelId(String raw) {
            if (raw == null) return DEFAULT_MODEL_ID;
            StringBuilder clean = new StringBuilder(Math.min(raw.length(), 128));
            raw.codePoints()
                    .filter(c -> !Character.isISOControl(c) && c != 0xA7 && Character.getType(c) != Character.FORMAT)
                    .limit(128)
                    .forEach(clean::appendCodePoint);
            String trimmed = clean.toString().trim().toLowerCase(Locale.ROOT);
            if (trimmed.isEmpty()) return DEFAULT_MODEL_ID;
            return LEGACY_KNUCKLE_MODEL.equals(trimmed) ? DEFAULT_MODEL_ID : trimmed;
        }

        public CouplerSpec withCouplerModelId(String nextId) {
            return new CouplerSpec(nextId, facing, pivotX, pivotY, pivotZ, contactX, contactY, contactZ, maxExtension);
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
                return AnchorTag.normalizeHorizontal(fallback);
            }
            if (Math.abs(dz) >= Math.abs(dx)) {
                return dz <= 0f ? Face.NORTH : Face.SOUTH;
            }
            return dx >= 0f ? Face.EAST : Face.WEST;
        }

        public CouplerSpec withFacing(Face nextFacing) {
            return new CouplerSpec(couplerModelId, nextFacing, pivotX, pivotY, pivotZ, contactX, contactY, contactZ, maxExtension);
        }

        /**
         * Updates {@link #facing()} to {@code nextFacing} AND rotates the horizontal lever arm
         * {@code (contact - pivot)} around {@code pivot} so {@code 车钩轴 -> 接触面} stays strictly aligned
         * with {@code nextFacing}.
         */
        public CouplerSpec withAlignedFacing(Face nextFacing) {
            Face target = AnchorTag.normalizeHorizontal(nextFacing);
            Face currentGeom = effectiveFacing();
            int cwSteps = Math.floorMod(cwIndex(target) - cwIndex(currentGeom), 4);
            if (cwSteps == 0) {
                return facing == target ? this : withFacing(target);
            }
            float[] rot = rotateVec3CW(contactX - pivotX, 0f, contactZ - pivotZ, cwSteps);
            return new CouplerSpec(
                    couplerModelId, target,
                    pivotX, pivotY, pivotZ,
                    cleanZero(pivotX + rot[0]), contactY, cleanZero(pivotZ + rot[2]),
                    maxExtension);
        }

        public CouplerSpec nextFacing() {
            Face next = switch (effectiveFacing()) {
                case NORTH -> Face.EAST;
                case EAST -> Face.SOUTH;
                case SOUTH -> Face.WEST;
                default -> Face.NORTH;
            };
            return withAlignedFacing(next);
        }

        public CouplerSpec withPivot(float x, float y, float z) {
            Face aligned = inferFacingFromGeometry(x, z, contactX, contactZ, facing);
            return new CouplerSpec(couplerModelId, aligned, x, y, z, contactX, contactY, contactZ, maxExtension);
        }

        public CouplerSpec withContact(float x, float y, float z) {
            Face aligned = inferFacingFromGeometry(pivotX, pivotZ, x, z, facing);
            return new CouplerSpec(couplerModelId, aligned, pivotX, pivotY, pivotZ, x, y, z, maxExtension);
        }

        private static int cwIndex(Face f) {
            return switch (AnchorTag.normalizeHorizontal(f)) {
                case EAST -> 1;
                case SOUTH -> 2;
                case WEST -> 3;
                default -> 0;
            };
        }

        public CouplerSpec withMaxExtension(float nextExt) {
            return new CouplerSpec(couplerModelId, facing, pivotX, pivotY, pivotZ, contactX, contactY, contactZ, nextExt);
        }

        public CouplerSpec rotateCW(int cwSteps) {
            int s = Math.floorMod(cwSteps, 4);
            if (s == 0) return this;
            float[] rp = rotateVec3CW(pivotX, pivotY, pivotZ, s);
            float[] rc = rotateVec3CW(contactX, contactY, contactZ, s);
            Face nextFace = facing;
            for (int i = 0; i < s; i++) {
                nextFace = switch (nextFace) {
                    case NORTH -> Face.EAST;
                    case EAST -> Face.SOUTH;
                    case SOUTH -> Face.WEST;
                    default -> Face.NORTH;
                };
            }
            return new CouplerSpec(couplerModelId, nextFace, rp[0], rp[1], rp[2], rc[0], rc[1], rc[2], maxExtension);
        }

        public CouplerSpec mirrorX() {
            Face nextFace = switch (facing) {
                case EAST -> Face.WEST;
                case WEST -> Face.EAST;
                default -> facing;
            };
            return new CouplerSpec(couplerModelId, nextFace,
                    cleanZero(-pivotX), pivotY, pivotZ,
                    cleanZero(-contactX), contactY, contactZ, maxExtension);
        }

        public CouplerSpec mirrorZ() {
            Face nextFace = switch (facing) {
                case NORTH -> Face.SOUTH;
                case SOUTH -> Face.NORTH;
                default -> facing;
            };
            return new CouplerSpec(couplerModelId, nextFace,
                    pivotX, pivotY, cleanZero(-pivotZ),
                    contactX, contactY, cleanZero(-contactZ), maxExtension);
        }

        public CouplerSpec flipVertical() {
            return new CouplerSpec(couplerModelId, facing,
                    pivotX, cleanZero(1.0f - pivotY), pivotZ,
                    contactX, cleanZero(1.0f - contactY), contactZ, maxExtension);
        }

        public CouplerSpec translated(float dx, float dy, float dz) {
            return new CouplerSpec(couplerModelId, facing,
                    pivotX + dx, pivotY + dy, pivotZ + dz,
                    contactX + dx, contactY + dy, contactZ + dz, maxExtension);
        }

        public long signature() {
            long h = 17L;
            h = h * 31L + couplerModelId.hashCode();
            h = h * 31L + facing.ordinal();
            h = h * 31L + Float.floatToIntBits(pivotX);
            h = h * 31L + Float.floatToIntBits(pivotY);
            h = h * 31L + Float.floatToIntBits(pivotZ);
            h = h * 31L + Float.floatToIntBits(contactX);
            h = h * 31L + Float.floatToIntBits(contactY);
            h = h * 31L + Float.floatToIntBits(contactZ);
            h = h * 31L + Float.floatToIntBits(maxExtension);
            return h;
        }

        private static float[] rotateVec3CW(float x, float y, float z, int s) {
            return switch (s) {
                case 1 -> new float[]{cleanZero(-z), y, cleanZero(x)};
                case 2 -> new float[]{cleanZero(-x), y, cleanZero(-z)};
                case 3 -> new float[]{cleanZero(z), y, cleanZero(-x)};
                default -> new float[]{x, y, z};
            };
        }

        private static float clampCoord(float v, float fallback) {
            return Float.isFinite(v) ? Math.max(-MAX_COORD, Math.min(MAX_COORD, v)) : fallback;
        }

        private static float cleanZero(float v) {
            return Math.abs(v) < 1e-6f ? 0f : v;
        }
    }

    /**
     * Face rendering pass tag for any Model Workbench group or leaf node (inherited by descendants
     * unless explicitly overridden on a child):
     * <ul>
     *   <li>{@link #AUTO} (默认): automatic pass based on mesh material metadata.</li>
     *   <li>{@link #OPAQUE} (不透明): forces Hexie Renderer opaque/solid face pass ({@code Pass.SOLID}).</li>
     *   <li>{@link #CUTOUT} (透明): forces Hexie Renderer alpha-tested cutout face pass ({@code Pass.CUTOUT}).</li>
     *   <li>{@link #GLASS} (玻璃): forces Hexie Renderer translucent glass face pass ({@code Pass.TRANSLUCENT}, double-sided).</li>
     * </ul>
     */
    public enum RenderLayer {
        AUTO("auto", "默认"),
        OPAQUE("opaque", "不透明"),
        CUTOUT("cutout", "透明"),
        GLASS("glass", "玻璃");

        private final String id;
        private final String label;

        RenderLayer(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public String id() { return id; }
        public String label() { return label; }

        public RenderLayer next() {
            RenderLayer[] all = values();
            return all[(ordinal() + 1) % all.length];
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

    /** Preset door kinematics modes for top-level {@link NodeType#DOOR} groups in Model Workbench ("忘了"). */
    public enum DoorMotionType {
        PLUG("plug", "塞拉门"),
        SLIDING("sliding", "滑动门"),
        FOLDING("folding", "折页门");

        private final String id;
        private final String label;

        DoorMotionType(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public String id() { return id; }
        public String label() { return label; }

        public static DoorMotionType fromId(String id) {
            if (id == null) return SLIDING;
            for (DoorMotionType t : values()) {
                if (t.id.equalsIgnoreCase(id)) return t;
            }
            return SLIDING;
        }

        public DoorMotionType next() {
            DoorMotionType[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    /** Signed cardinal axis used for door slide, plug-outward, and folding-rotation direction settings. */
    public enum DoorDirection {
        POS_X("+x", "+X", 1f, 0f, 0f, 0, 1f),
        NEG_X("-x", "-X", -1f, 0f, 0f, 0, -1f),
        POS_Y("+y", "+Y", 0f, 1f, 0f, 1, 1f),
        NEG_Y("-y", "-Y", 0f, -1f, 0f, 1, -1f),
        POS_Z("+z", "+Z", 0f, 0f, 1f, 2, 1f),
        NEG_Z("-z", "-Z", 0f, 0f, -1f, 2, -1f);

        private final String id;
        private final String label;
        private final float dx;
        private final float dy;
        private final float dz;
        private final int axisIndex;
        private final float sign;

        DoorDirection(String id, String label, float dx, float dy, float dz, int axisIndex, float sign) {
            this.id = id;
            this.label = label;
            this.dx = dx;
            this.dy = dy;
            this.dz = dz;
            this.axisIndex = axisIndex;
            this.sign = sign;
        }

        public String id() { return id; }
        public String label() { return label; }
        public float dx() { return dx; }
        public float dy() { return dy; }
        public float dz() { return dz; }
        public int axisIndex() { return axisIndex; }
        public float sign() { return sign; }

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

        /** Picks a clean default perpendicular horizontal outward direction for a given slide direction. */
        public DoorDirection defaultOutwardForSlide() {
            return switch (this.axisIndex) {
                case 0 -> NEG_Z; // X slide -> -Z outward
                case 2 -> POS_X; // Z slide -> +X outward
                default -> NEG_Z; // Y slide -> -Z outward
            };
        }

        /** Picks a clean default perpendicular horizontal slide direction for a given outward direction. */
        public DoorDirection defaultSlideForOutward() {
            return switch (this.axisIndex) {
                case 0 -> POS_Z; // X outward -> +Z slide
                case 2 -> POS_X; // Z outward -> +X slide
                default -> POS_X; // Y outward -> +X slide
            };
        }

        public DoorDirection next() {
            DoorDirection[] all = values();
            return all[(ordinal() + 1) % all.length];
        }

        /** Rotates this signed cardinal axis CW around Y by {@code cwSteps * 90°}: {@code (x, y, z) -> (-z, y, x)}. */
        public DoorDirection rotateCW(int cwSteps) {
            int s = Math.floorMod(cwSteps, 4);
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

        /** Mirrors a polar (translation) direction across YZ plane (flips X: {@code FRONT_BACK}). */
        public DoorDirection mirrorX() {
            return axisIndex == 0 ? opposite() : this;
        }

        /** Mirrors a polar (translation) direction across XZ plane (flips Y: vertical flip). */
        public DoorDirection mirrorY() {
            return axisIndex == 1 ? opposite() : this;
        }

        /** Mirrors a polar (translation) direction across XY plane (flips Z: {@code LEFT_RIGHT}). */
        public DoorDirection mirrorZ() {
            return axisIndex == 2 ? opposite() : this;
        }

        /** Mirrors an axial (rotation-axis) direction across YZ plane (flips Y &amp; Z: {@code FRONT_BACK}). */
        public DoorDirection mirrorAxialX() {
            return axisIndex == 0 ? this : opposite();
        }

        /** Mirrors an axial (rotation-axis) direction across XZ plane (flips X &amp; Z: vertical flip). */
        public DoorDirection mirrorAxialY() {
            return axisIndex == 1 ? this : opposite();
        }

        /** Mirrors an axial (rotation-axis) direction across XY plane (flips X &amp; Y: {@code LEFT_RIGHT}). */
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

        public static DoorDirection dominantFromVec(float x, float y, float z, DoorDirection fallback) {
            float ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
            float max = Math.max(ax, Math.max(ay, az));
            if (!Float.isFinite(max) || max < 1e-4f) {
                return fallback != null ? fallback : POS_X;
            }
            if (ax >= ay && ax >= az) return x >= 0f ? POS_X : NEG_X;
            if (ay >= ax && ay >= az) return y >= 0f ? POS_Y : NEG_Y;
            return z >= 0f ? POS_Z : NEG_Z;
        }
    }

    /**
     * Door preset configuration for top-level {@link NodeType#DOOR} roots:
     * <ul>
     *   <li>{@link DoorMotionType#PLUG} (塞拉门): moves outward by 1 pixel ({@value #PLUG_OUTWARD_PIXELS} block)
     *       at {@value #PLUG_UNPLUG_TIME}, then translates along {@code moveDirection} to {@code 1.0}.</li>
     *   <li>{@link DoorMotionType#SLIDING} (滑动门): translates directly along {@code moveDirection}.</li>
     *   <li>{@link DoorMotionType#FOLDING} (折页门): rotates around {@code moveDirection} axis (default ±90° around Y).</li>
     * </ul>
     */
    public record DoorPreset(
            DoorMotionType motionType,
            DoorDirection moveDirection,
            DoorDirection outwardDirection
    ) {
        /** Exact 1 Minecraft pixel outward travel (1/16 block = 0.0625). */
        public static final float PLUG_OUTWARD_PIXELS = 1.0f / 16.0f;
        /** Normalized time where the plug door completes its 1px outward unplug phase. */
        public static final float PLUG_UNPLUG_TIME = 0.25f;
        public static final float DEFAULT_SLIDE_DISTANCE = 0.85f;
        public static final float DEFAULT_FOLD_ANGLE_DEG = 90.0f;

        public static final DoorPreset DEFAULT =
                new DoorPreset(DoorMotionType.SLIDING, DoorDirection.POS_X, DoorDirection.NEG_Z);

        public DoorPreset {
            motionType = motionType != null ? motionType : DoorMotionType.SLIDING;
            moveDirection = moveDirection != null
                    ? moveDirection
                    : (motionType == DoorMotionType.FOLDING ? DoorDirection.POS_Y : DoorDirection.POS_X);
            if (outwardDirection == null || outwardDirection.isParallelTo(moveDirection)) {
                outwardDirection = moveDirection.defaultOutwardForSlide();
            }
        }

        public DoorPreset withMotionType(DoorMotionType nextType) {
            DoorMotionType t = nextType != null ? nextType : DoorMotionType.SLIDING;
            if (t == motionType) return this;
            DoorDirection nextMove = moveDirection;
            DoorDirection nextOut = outwardDirection;
            if (t == DoorMotionType.FOLDING) {
                if (nextMove.axisIndex() != 1) {
                    nextMove = DoorDirection.POS_Y;
                }
            } else if (motionType == DoorMotionType.FOLDING && nextMove.axisIndex() == 1) {
                nextMove = DoorDirection.POS_X;
                nextOut = DoorDirection.NEG_Z;
            }
            if (nextOut.isParallelTo(nextMove)) {
                nextOut = nextMove.defaultOutwardForSlide();
            }
            return new DoorPreset(t, nextMove, nextOut);
        }

        public DoorPreset withMoveDirection(DoorDirection nextMove) {
            if (nextMove == null) return this;
            DoorDirection nextOut = outwardDirection;
            if (nextOut.isParallelTo(nextMove)) {
                nextOut = !moveDirection.isParallelTo(nextMove)
                        ? moveDirection
                        : nextMove.defaultOutwardForSlide();
            }
            return new DoorPreset(motionType, nextMove, nextOut);
        }

        public DoorPreset withOutwardDirection(DoorDirection nextOutward) {
            if (nextOutward == null) return this;
            DoorDirection nextMove = moveDirection;
            if (nextMove.isParallelTo(nextOutward)) {
                nextMove = !outwardDirection.isParallelTo(nextOutward)
                        ? outwardDirection
                        : nextOutward.defaultSlideForOutward();
            }
            return new DoorPreset(motionType, nextMove, nextOutward);
        }

        /** Rotates this door preset CW around Y by {@code cwSteps * 90°}. */
        public DoorPreset rotateCW(int cwSteps) {
            int s = Math.floorMod(cwSteps, 4);
            if (s == 0) return this;
            return new DoorPreset(motionType, moveDirection.rotateCW(s), outwardDirection.rotateCW(s));
        }

        /** Mirrors this door preset across YZ plane (flips X: Minecraft {@code Mirror.FRONT_BACK}). */
        public DoorPreset mirrorX() {
            DoorDirection nextMove = motionType == DoorMotionType.FOLDING
                    ? moveDirection.mirrorAxialX()
                    : moveDirection.mirrorX();
            DoorDirection nextOut = outwardDirection.mirrorX();
            return new DoorPreset(motionType, nextMove, nextOut);
        }

        /** Mirrors this door preset across XY plane (flips Z: Minecraft {@code Mirror.LEFT_RIGHT}). */
        public DoorPreset mirrorZ() {
            DoorDirection nextMove = motionType == DoorMotionType.FOLDING
                    ? moveDirection.mirrorAxialZ()
                    : moveDirection.mirrorZ();
            DoorDirection nextOut = outwardDirection.mirrorZ();
            return new DoorPreset(motionType, nextMove, nextOut);
        }

        /** Vertically flips this door preset across XZ mid-plane (flips Y: TOP &lt;-&gt; BOTTOM half). */
        public DoorPreset flipVertical() {
            DoorDirection nextMove = motionType == DoorMotionType.FOLDING
                    ? moveDirection.mirrorAxialY()
                    : moveDirection.mirrorY();
            DoorDirection nextOut = outwardDirection.mirrorY();
            return new DoorPreset(motionType, nextMove, nextOut);
        }

        /** Generates smoothstep keyframes for this door preset starting from {@code startFrame}. */
        public List<Keyframe> buildKeyframes(Keyframe startFrame, float slideDistance, float foldAngleDeg) {
            Keyframe base = startFrame != null
                    ? startFrame.withTime(0.0f)
                    : new Keyframe(0.0f, 0f, 0f, 0f, 0f, 0f, 0f);
            float dist = (Float.isFinite(slideDistance) && slideDistance >= 0.01f)
                    ? slideDistance : DEFAULT_SLIDE_DISTANCE;
            float angle = (Float.isFinite(foldAngleDeg) && foldAngleDeg >= 1.0f)
                    ? foldAngleDeg : DEFAULT_FOLD_ANGLE_DEG;

            return switch (motionType) {
                case PLUG -> {
                    float ox = outwardDirection.dx() * PLUG_OUTWARD_PIXELS;
                    float oy = outwardDirection.dy() * PLUG_OUTWARD_PIXELS;
                    float oz = outwardDirection.dz() * PLUG_OUTWARD_PIXELS;
                    Keyframe unplug = new Keyframe(
                            PLUG_UNPLUG_TIME,
                            cleanZero(base.posX() + ox),
                            cleanZero(base.posY() + oy),
                            cleanZero(base.posZ() + oz),
                            base.rotX(), base.rotY(), base.rotZ());
                    Keyframe open = new Keyframe(
                            1.0f,
                            cleanZero(base.posX() + ox + moveDirection.dx() * dist),
                            cleanZero(base.posY() + oy + moveDirection.dy() * dist),
                            cleanZero(base.posZ() + oz + moveDirection.dz() * dist),
                            base.rotX(), base.rotY(), base.rotZ());
                    yield List.of(base, unplug, open);
                }
                case SLIDING -> {
                    Keyframe open = new Keyframe(
                            1.0f,
                            cleanZero(base.posX() + moveDirection.dx() * dist),
                            cleanZero(base.posY() + moveDirection.dy() * dist),
                            cleanZero(base.posZ() + moveDirection.dz() * dist),
                            base.rotX(), base.rotY(), base.rotZ());
                    yield List.of(base, open);
                }
                case FOLDING -> {
                    Keyframe open = new Keyframe(
                            1.0f,
                            base.posX(), base.posY(), base.posZ(),
                            cleanZero(base.rotX() + moveDirection.dx() * angle),
                            cleanZero(base.rotY() + moveDirection.dy() * angle),
                            cleanZero(base.rotZ() + moveDirection.dz() * angle));
                    yield List.of(base, open);
                }
            };
        }

        /** Extracts positive linear slide travel distance from existing keyframes, or {@link #DEFAULT_SLIDE_DISTANCE}. */
        public float extractSlideDistance(List<Keyframe> keyframes) {
            if (keyframes == null || keyframes.size() < 2) return DEFAULT_SLIDE_DISTANCE;
            Keyframe ref = (motionType == DoorMotionType.PLUG && keyframes.size() >= 3)
                    ? keyframes.get(1)
                    : keyframes.get(0);
            Keyframe end = keyframes.get(keyframes.size() - 1);
            float dx = end.posX() - ref.posX();
            float dy = end.posY() - ref.posY();
            float dz = end.posZ() - ref.posZ();
            float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            return len >= 0.05f ? len : DEFAULT_SLIDE_DISTANCE;
        }

        /** Extracts positive fold rotation angle in degrees from existing keyframes, or {@link #DEFAULT_FOLD_ANGLE_DEG}. */
        public float extractFoldAngle(List<Keyframe> keyframes) {
            if (keyframes == null || keyframes.size() < 2) return DEFAULT_FOLD_ANGLE_DEG;
            Keyframe start = keyframes.get(0);
            Keyframe end = keyframes.get(keyframes.size() - 1);
            float drx = Math.abs(end.rotX() - start.rotX());
            float dry = Math.abs(end.rotY() - start.rotY());
            float drz = Math.abs(end.rotZ() - start.rotZ());
            float max = Math.max(drx, Math.max(dry, drz));
            return max >= 1.0f ? max : DEFAULT_FOLD_ANGLE_DEG;
        }

        /**
         * Infers the best-matching {@link DoorPreset} from saved keyframes so legacy saves,
         * network-synced scenes, and rotated/mirrored blocks automatically reflect their mode and direction.
         */
        public static DoorPreset inferFromKeyframes(List<Keyframe> keyframes) {
            if (keyframes == null || keyframes.size() < 2) return DEFAULT;
            Keyframe first = keyframes.get(0);
            Keyframe last = keyframes.get(keyframes.size() - 1);

            if (keyframes.size() >= 3) {
                Keyframe mid = keyframes.get(1);
                float d1x = mid.posX() - first.posX();
                float d1y = mid.posY() - first.posY();
                float d1z = mid.posZ() - first.posZ();
                float d1Len = (float) Math.sqrt(d1x * d1x + d1y * d1y + d1z * d1z);

                float d2x = last.posX() - mid.posX();
                float d2y = last.posY() - mid.posY();
                float d2z = last.posZ() - mid.posZ();
                float d2Len = (float) Math.sqrt(d2x * d2x + d2y * d2y + d2z * d2z);

                if (d1Len >= 0.01f && d1Len <= 0.30f) {
                    DoorDirection outDir = DoorDirection.dominantFromVec(d1x, d1y, d1z, DoorDirection.NEG_Z);
                    DoorDirection slideDir = d2Len >= 0.01f
                            ? DoorDirection.dominantFromVec(d2x, d2y, d2z, outDir.defaultSlideForOutward())
                            : outDir.defaultSlideForOutward();
                    if (!outDir.isParallelTo(slideDir)) {
                        return new DoorPreset(DoorMotionType.PLUG, slideDir, outDir);
                    }
                }
            }

            float drx = last.rotX() - first.rotX();
            float dry = last.rotY() - first.rotY();
            float drz = last.rotZ() - first.rotZ();
            float maxRot = Math.max(Math.abs(drx), Math.max(Math.abs(dry), Math.abs(drz)));

            float dpx = last.posX() - first.posX();
            float dpy = last.posY() - first.posY();
            float dpz = last.posZ() - first.posZ();
            float maxPos = Math.max(Math.abs(dpx), Math.max(Math.abs(dpy), Math.abs(dpz)));

            if (maxRot >= 1.0f && (maxPos < 0.05f || maxRot >= 15.0f)) {
                DoorDirection rotDir = DoorDirection.dominantFromVec(drx, dry, drz, DoorDirection.POS_Y);
                return new DoorPreset(DoorMotionType.FOLDING, rotDir, rotDir.defaultOutwardForSlide());
            }

            DoorDirection slideDir = DoorDirection.dominantFromVec(dpx, dpy, dpz, DoorDirection.POS_X);
            return new DoorPreset(DoorMotionType.SLIDING, slideDir, slideDir.defaultOutwardForSlide());
        }

        private static float cleanZero(float v) {
            return Math.abs(v) < 1e-6f ? 0f : v;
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
    ) implements WorkbenchBox<CollisionBox> {
        public static final float MIN_COORD = WorkbenchBox.MIN_COORD;
        public static final float MAX_COORD = WorkbenchBox.MAX_COORD;
        public static final float MIN_SIZE = WorkbenchBox.MIN_SIZE;

        public CollisionBox {
            id = (id == null || id.isBlank()) ? shortId() : id;
            name = (name == null || name.isBlank()) ? "碰撞箱" : name;
            var bounds = WorkbenchBox.normalized(minX, minY, minZ, maxX, maxY, maxZ);
            minX = bounds.minX();
            minY = bounds.minY();
            minZ = bounds.minZ();
            maxX = bounds.maxX();
            maxY = bounds.maxY();
            maxZ = bounds.maxZ();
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

        /**
         * Transforms all 8 corners of this anchor-space box by a root door animation matrix {@code animMat}
         * (which operates in anchor-center space {@code (x - 0.5, y, z - 0.5)}) and returns the tight
         * axis-aligned {@link CollisionBox} back in anchor-corner space.
         */
        @Override
        public CollisionBox transformedByRootAnim(Mat4 animMat) {
            if (animMat == null || animMat == Mat4.IDENTITY) return this;
            var b = transformedBounds(animMat);
            if (!Float.isFinite(b.minX())) return this;
            return new CollisionBox(id, name, b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ(), enabled);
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
            List<CollisionBox> doorInteractBoxes, AnchorTag anchorTag, DoorPreset doorPreset,
            RenderLayer renderLayer, CouplerSpec couplerSpec, LampSpec lampSpec, float glassOpacity
    ) implements WorkbenchScene.Part<CollisionBox> {
        public static final String BUILTIN_CUBE_HASH = ModelWorkbenchCellData.WorkbenchNode.BUILTIN_CUBE_HASH;
        public static final float MAX_POS = ModelWorkbenchCellData.WorkbenchNode.MAX_POS;
        public static final float MAX_SCALE = ModelWorkbenchCellData.WorkbenchNode.MAX_SCALE;
        public static final int MAX_DEPTH = ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH;
        public static final int MAX_CHILDREN = ModelWorkbenchCellData.WorkbenchNode.MAX_CHILDREN;
        public static final int MAX_KEYFRAMES = ModelWorkbenchCellData.WorkbenchNode.MAX_KEYFRAMES;
        public static final int MAX_COLLISION_BOXES = ModelWorkbenchCellData.WorkbenchNode.MAX_COLLISION_BOXES;
        public static final float MIN_GLASS_OPACITY = ModelWorkbenchCellData.WorkbenchNode.MIN_GLASS_OPACITY;
        public static final float MAX_GLASS_OPACITY = ModelWorkbenchCellData.WorkbenchNode.MAX_GLASS_OPACITY;
        public static final float DEFAULT_GLASS_OPACITY = ModelWorkbenchCellData.WorkbenchNode.DEFAULT_GLASS_OPACITY;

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
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes,
                    List.of(), AnchorTag.NONE, null, RenderLayer.AUTO, null, LampSpec.NONE, DEFAULT_GLASS_OPACITY);
        }

        public Node(
                String id, String name, boolean group, boolean visible, boolean locked,
                float posX, float posY, float posZ,
                float rotX, float rotY, float rotZ,
                float scaleX, float scaleY, float scaleZ,
                float pivotX, float pivotY, float pivotZ,
                String meshHash, String textureHash, String sourceFormat,
                List<Node> children, NodeType nodeType, int doorDurationTicks,
                List<Keyframe> doorKeyframes, List<CollisionBox> collisionBoxes,
                List<CollisionBox> doorInteractBoxes, AnchorTag anchorTag) {
            this(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes,
                    doorInteractBoxes, anchorTag, null, RenderLayer.AUTO, null, LampSpec.NONE, DEFAULT_GLASS_OPACITY);
        }

        public Node(
                String id, String name, boolean group, boolean visible, boolean locked,
                float posX, float posY, float posZ,
                float rotX, float rotY, float rotZ,
                float scaleX, float scaleY, float scaleZ,
                float pivotX, float pivotY, float pivotZ,
                String meshHash, String textureHash, String sourceFormat,
                List<Node> children, NodeType nodeType, int doorDurationTicks,
                List<Keyframe> doorKeyframes, List<CollisionBox> collisionBoxes,
                List<CollisionBox> doorInteractBoxes, AnchorTag anchorTag, DoorPreset doorPreset) {
            this(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes,
                    doorInteractBoxes, anchorTag, doorPreset, RenderLayer.AUTO, null, LampSpec.NONE, DEFAULT_GLASS_OPACITY);
        }

        public Node(
                String id, String name, boolean group, boolean visible, boolean locked,
                float posX, float posY, float posZ,
                float rotX, float rotY, float rotZ,
                float scaleX, float scaleY, float scaleZ,
                float pivotX, float pivotY, float pivotZ,
                String meshHash, String textureHash, String sourceFormat,
                List<Node> children, NodeType nodeType, int doorDurationTicks,
                List<Keyframe> doorKeyframes, List<CollisionBox> collisionBoxes,
                List<CollisionBox> doorInteractBoxes, AnchorTag anchorTag, DoorPreset doorPreset,
                RenderLayer renderLayer) {
            this(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes,
                    doorInteractBoxes, anchorTag, doorPreset, renderLayer, null, LampSpec.NONE, DEFAULT_GLASS_OPACITY);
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
            doorDurationTicks = WorkbenchScene.normalizeDoorTicks(doorDurationTicks);
            doorKeyframes = doorKeyframes == null ? List.of() : List.copyOf(doorKeyframes);
            collisionBoxes = WorkbenchBox.merge(collisionBoxes, nodeType == NodeType.DOOR ? doorInteractBoxes : null);
            doorInteractBoxes = List.of();
            anchorTag = anchorTag == null ? AnchorTag.NONE : anchorTag;
            doorPreset = doorPreset != null ? doorPreset : DoorPreset.inferFromKeyframes(doorKeyframes);
            renderLayer = renderLayer != null ? renderLayer : RenderLayer.AUTO;
            couplerSpec = nodeType == NodeType.COUPLER
                    ? (couplerSpec != null ? couplerSpec : CouplerSpec.DEFAULT)
                    : null;
            lampSpec = lampSpec != null ? lampSpec : LampSpec.NONE;
            glassOpacity = Float.isFinite(glassOpacity)
                    ? Math.max(MIN_GLASS_OPACITY, Math.min(MAX_GLASS_OPACITY, glassOpacity))
                    : DEFAULT_GLASS_OPACITY;
        }

        @Override
        public boolean isDoor() {
            return nodeType == NodeType.DOOR;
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
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withVisible(boolean next) {
            return new Node(id, name, group, next, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withLocked(boolean next) {
            return new Node(id, name, group, visible, next, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withPos(float x, float y, float z) {
            return new Node(id, name, group, visible, locked, x, y, z, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withRot(float rx, float ry, float rz) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rx, ry, rz,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withScale(float sx, float sy, float sz) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    sx, sy, sz, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withPivot(float x, float y, float z) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, x, y, z, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withTrs(float px, float py, float pz, float rx, float ry, float rz, float sx, float sy, float sz) {
            return new Node(id, name, group, visible, locked, px, py, pz, rx, ry, rz,
                    sx, sy, sz, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        /**
         * Returns the anchor-center local door hinge point {@code H = (posX + pivotX, posY + pivotY, posZ + pivotZ)}
         * used as the rotation pivot by {@link #doorAnimationMatrix(float)} and moving carriage door poses.
         */
        public float[] doorHingeLocalPos() {
            return new float[]{posX + pivotX, posY + pivotY, posZ + pivotZ};
        }

        /**
         * Moves the door rotation hinge {@code H = pos + pivot} directly to {@code H' = (hx, hy, hz)} while keeping
         * the closed-door mesh ({@link #localMatrix()}) strictly stationary in place, even with non-zero rotation
         * or non-unit scale.
         */
        public Node withMovedDoorHinge(float hx, float hy, float hz) {
            float curHx = posX + pivotX;
            float curHy = posY + pivotY;
            float curHz = posZ + pivotZ;
            float tx = Float.isFinite(hx) ? clamp(hx, -MAX_POS * 2f, MAX_POS * 2f) : curHx;
            float ty = Float.isFinite(hy) ? clamp(hy, -MAX_POS * 2f, MAX_POS * 2f) : curHy;
            float tz = Float.isFinite(hz) ? clamp(hz, -MAX_POS * 2f, MAX_POS * 2f) : curHz;
            double dhx = (double) tx - (double) curHx;
            double dhy = (double) ty - (double) curHy;
            double dhz = (double) tz - (double) curHz;

            // Exact inverse of RS = Rz(rotZ) * Ry(rotY) * Rx(rotX) * S(scaleX, scaleY, scaleZ):
            // deltaPivot = S^{-1} * Rx(-rotX) * Ry(-rotY) * Rz(-rotZ) * deltaH
            Mat4 invR = Mat4.IDENTITY;
            if (rotX != 0f) invR = invR.mul(Mat4.rotationX(Math.toRadians(-rotX)));
            if (rotY != 0f) invR = invR.mul(Mat4.rotationY(Math.toRadians(-rotY)));
            if (rotZ != 0f) invR = invR.mul(Mat4.rotationZ(Math.toRadians(-rotZ)));
            Vec unrot = invR.transformPosition(new Vec(dhx, dhy, dhz));
            double dpx = unrot.x() / scaleX;
            double dpy = unrot.y() / scaleY;
            double dpz = unrot.z() / scaleZ;

            float nextPivotX = cleanZero(clamp((float) (pivotX + dpx), -MAX_POS, MAX_POS));
            float nextPivotY = cleanZero(clamp((float) (pivotY + dpy), -MAX_POS, MAX_POS));
            float nextPivotZ = cleanZero(clamp((float) (pivotZ + dpz), -MAX_POS, MAX_POS));
            float nextPosX = cleanZero(clamp(tx - nextPivotX, -MAX_POS, MAX_POS));
            float nextPosY = cleanZero(clamp(ty - nextPivotY, -MAX_POS, MAX_POS));
            float nextPosZ = cleanZero(clamp(tz - nextPivotZ, -MAX_POS, MAX_POS));

            return new Node(id, name, group, visible, locked,
                    nextPosX, nextPosY, nextPosZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, nextPivotX, nextPivotY, nextPivotZ,
                    meshHash, textureHash, sourceFormat, children, nodeType, doorDurationTicks,
                    doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag, doorPreset, renderLayer,
                    couplerSpec, lampSpec, glassOpacity);
        }

        private static float cleanZero(float v) {
            return Math.abs(v) < 1e-6f ? 0f : v;
        }

        public Node withTextureHash(String nextTexHash) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, nextTexHash == null ? "" : nextTexHash,
                    sourceFormat, children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes,
                    doorInteractBoxes, anchorTag, doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withChildren(List<Node> nextChildren) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    nextChildren, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withNodeType(NodeType nextType) {
            NodeType safeType = nextType != null ? nextType : NodeType.STATIC;
            List<Keyframe> kfs = safeType == NodeType.DOOR && doorKeyframes.isEmpty()
                    ? Keyframe.defaultDoor() : doorKeyframes;
            DoorPreset preset = (safeType == NodeType.DOOR && doorKeyframes.isEmpty())
                    ? DoorPreset.DEFAULT : doorPreset;
            CouplerSpec nextCoupler = safeType == NodeType.COUPLER
                    ? (couplerSpec != null ? couplerSpec : CouplerSpec.DEFAULT)
                    : null;
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, safeType, doorDurationTicks, kfs, collisionBoxes, doorInteractBoxes, anchorTag, preset,
                    renderLayer, nextCoupler, lampSpec, glassOpacity);
        }

        public Node withDoorDurationTicks(int ticks) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, ticks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withDoorKeyframes(List<Keyframe> nextKeyframes) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, Keyframe.sorted(nextKeyframes), collisionBoxes,
                    doorInteractBoxes, anchorTag, doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withDoorPreset(DoorPreset nextPreset) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes,
                    doorInteractBoxes, anchorTag, nextPreset != null ? nextPreset : DoorPreset.inferFromKeyframes(doorKeyframes),
                    renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        /**
         * Rebuilds this door root's keyframes for {@code nextPreset}, preserving the start keyframe
         * pose plus existing slide distance and fold rotation angle.
         */
        public Node applyDoorPreset(DoorPreset nextPreset) {
            if (nextPreset == null) return this;
            Keyframe startKf = doorKeyframes.isEmpty()
                    ? new Keyframe(0.0f, 0f, 0f, 0f, 0f, 0f, 0f)
                    : doorKeyframes.get(0);
            float slideDist = doorPreset.extractSlideDistance(doorKeyframes);
            float foldAngle = doorPreset.extractFoldAngle(doorKeyframes);
            List<Keyframe> nextKfs = nextPreset.buildKeyframes(startKf, slideDist, foldAngle);
            return this.withDoorPreset(nextPreset).withDoorKeyframes(nextKfs);
        }

        /**
         * Replaces keyframe {@code idx} with {@code nextKf}. In {@link DoorMotionType#PLUG} (塞拉门)
         * 3-frame layout, editing the start frame keeps the intermediate 1px outward unplug frame aligned.
         */
        public Node withUpdatedDoorKeyframe(int idx, Keyframe nextKf) {
            if (nextKf == null || idx < 0 || idx >= doorKeyframes.size()) return this;
            List<Keyframe> list = new ArrayList<>(doorKeyframes);
            list.set(idx, nextKf);
            if (idx == 0 && list.size() == 3 && doorPreset.motionType() == DoorMotionType.PLUG) {
                Keyframe mid = list.get(1);
                DoorDirection out = doorPreset.outwardDirection();
                list.set(1, new Keyframe(
                        mid.time(),
                        nextKf.posX() + out.dx() * DoorPreset.PLUG_OUTWARD_PIXELS,
                        nextKf.posY() + out.dy() * DoorPreset.PLUG_OUTWARD_PIXELS,
                        nextKf.posZ() + out.dz() * DoorPreset.PLUG_OUTWARD_PIXELS,
                        nextKf.rotX(), nextKf.rotY(), nextKf.rotZ()));
            }
            return this.withDoorKeyframes(list);
        }

        public Node withCollisionBoxes(List<CollisionBox> nextBoxes) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, nextBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withDoorInteractBoxes(List<CollisionBox> nextBoxes) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, nextBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withAnchorTag(AnchorTag nextTag) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, nextTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withRenderLayer(RenderLayer nextLayer) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, nextLayer != null ? nextLayer : RenderLayer.AUTO, couplerSpec, lampSpec, glassOpacity);
        }

        public Node withCouplerSpec(CouplerSpec nextSpec) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, nextSpec, lampSpec, glassOpacity);
        }

        public Node withLampSpec(LampSpec nextSpec) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, nextSpec != null ? nextSpec : LampSpec.NONE, glassOpacity);
        }

        public Node withGlassOpacity(float nextOpacity) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag,
                    doorPreset, renderLayer, couplerSpec, lampSpec, nextOpacity);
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
                    dupBoxes, dupInteract, AnchorTag.NONE, doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
        }

        public Mat4 localMatrix() {
            return composeTransform(posX, posY, posZ, rotX, rotY, rotZ, scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ);
        }

        @Override
        public Mat4 doorAnimationMatrix(float progress) {
            if (nodeType != NodeType.DOOR || doorKeyframes.isEmpty()) return Mat4.IDENTITY;
            Keyframe kf = Keyframe.sample(doorKeyframes, progress);
            return composeTransform(kf.posX(), kf.posY(), kf.posZ(),
                    kf.rotX(), kf.rotY(), kf.rotZ(), 1f, 1f, 1f,
                    pivotX + posX, pivotY + posY, pivotZ + posZ);
        }

        public long collisionSignature(int depth) {
            long h = 17L;
            if (depth > MAX_DEPTH) return h;
            h = h * 31L + nodeType.ordinal();
            for (CollisionBox cb : collisionBoxes) h = h * 31L + cb.signature();
            for (Node c : children) h = h * 31L + c.collisionSignature(depth + 1);
            return h;
        }

        /**
         * Decomposes an arbitrary local affine matrix {@code localMat} into
         * {@code {posX, posY, posZ, rotX, rotY, rotZ, scaleX, scaleY, scaleZ}} preserving {@code (pivotX, pivotY, pivotZ)}
         * for {@link #composeTransform}. Uses Gram-Schmidt / QR orthogonalization when {@code localMat} carries shear.
         */
        public static float[] decomposeLocalTransform(Mat4 localMat, float pivotX, float pivotY, float pivotZ) {
            if (localMat == null) {
                return new float[]{0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f};
            }
            double c0x = localMat.get(0, 0), c0y = localMat.get(1, 0), c0z = localMat.get(2, 0);
            double c1x = localMat.get(0, 1), c1y = localMat.get(1, 1), c1z = localMat.get(2, 1);
            double c2x = localMat.get(0, 2), c2y = localMat.get(1, 2), c2z = localMat.get(2, 2);

            double det = localMat.determinant3x3();
            double len0 = Math.hypot(Math.hypot(c0x, c0y), c0z);
            double e0x, e0y, e0z;
            if (len0 > 1e-9) {
                double s0 = det < 0.0 ? -len0 : len0;
                e0x = c0x / s0; e0y = c0y / s0; e0z = c0z / s0;
            } else {
                e0x = 1.0; e0y = 0.0; e0z = 0.0;
            }

            double dot10 = c1x * e0x + c1y * e0y + c1z * e0z;
            double o1x = c1x - dot10 * e0x;
            double o1y = c1y - dot10 * e0y;
            double o1z = c1z - dot10 * e0z;
            double len1 = Math.hypot(Math.hypot(o1x, o1y), o1z);
            double e1x, e1y, e1z;
            if (len1 > 1e-9) {
                e1x = o1x / len1; e1y = o1y / len1; e1z = o1z / len1;
            } else {
                // Pick an arbitrary unit vector perpendicular to e0
                if (Math.abs(e0x) < 0.9) {
                    o1x = 0.0; o1y = -e0z; o1z = e0y;
                } else {
                    o1x = -e0z; o1y = 0.0; o1z = e0x;
                }
                double l = Math.hypot(Math.hypot(o1x, o1y), o1z);
                e1x = l > 1e-9 ? o1x / l : 0.0;
                e1y = l > 1e-9 ? o1y / l : 1.0;
                e1z = l > 1e-9 ? o1z / l : 0.0;
            }

            // Right-handed third axis e2 = e0 x e1 (guarantees proper SO(3) rotation matrix det = +1)
            double e2x = e0y * e1z - e0z * e1y;
            double e2y = e0z * e1x - e0x * e1z;
            double e2z = e0x * e1y - e0y * e1x;

            double sx = c0x * e0x + c0y * e0y + c0z * e0z;
            double sy = c1x * e1x + c1y * e1y + c1z * e1z;
            double sz = c2x * e2x + c2y * e2y + c2z * e2z;

            Mat4 rotMat = Mat4.fromAffineRows(
                    e0x, e1x, e2x, 0.0,
                    e0y, e1y, e2y, 0.0,
                    e0z, e1z, e2z, 0.0);
            float[] euler = extractZyxEulerDegrees(rotMat);

            Vec pivWorld = localMat.transformPosition(new Vec(pivotX, pivotY, pivotZ));
            float px = cleanZero(clamp((float) (pivWorld.x() - pivotX), -MAX_POS, MAX_POS));
            float py = cleanZero(clamp((float) (pivWorld.y() - pivotY), -MAX_POS, MAX_POS));
            float pz = cleanZero(clamp((float) (pivWorld.z() - pivotZ), -MAX_POS, MAX_POS));
            float fsx = cleanZero(clampScale((float) sx));
            float fsy = cleanZero(clampScale((float) sy));
            float fsz = cleanZero(clampScale((float) sz));

            return new float[]{px, py, pz, euler[0], euler[1], euler[2], fsx, fsy, fsz};
        }

        /**
         * Rotates this node around an arbitrary world-space center {@code worldCenter3} and world-space axis
         * {@code worldAxis3} by {@code deltaDeg} degrees, composing exact 3×3 rotation matrices (zero Euler
         * distortion / gimbal-lock coupling) and compensating {@code pos} so {@code worldCenter3} stays stationary.
         * Works identically for both World-space and Local-space rotations (pass node's local world axis for Local).
         */
        public Node rotateAroundWorldCenter(Mat4 parentWorldMat, float[] worldCenter3, float[] worldAxis3, float deltaDeg) {
            if (!Float.isFinite(deltaDeg) || Math.abs(deltaDeg) < 1e-6f) return this;
            if (worldAxis3 == null || worldAxis3.length < 3 || worldCenter3 == null || worldCenter3.length < 3) {
                return this;
            }
            double ax = worldAxis3[0], ay = worldAxis3[1], az = worldAxis3[2];
            double aLen = Math.hypot(Math.hypot(ax, ay), az);
            if (aLen < 1e-9) return this;
            Vec unitAxis = new Vec(ax / aLen, ay / aLen, az / aLen);

            Mat4 mParent = parentWorldMat != null ? parentWorldMat : Mat4.IDENTITY;
            Mat4 rParent = orthonormalLinear(mParent);
            Mat4 rParentT = transposeLinear(rParent);
            Mat4 rDeltaWorld = Mat4.rotationAxis(Math.toRadians(deltaDeg), unitAxis);
            Mat4 rDeltaParent = rParentT.mul(rDeltaWorld).mul(rParent);

            Mat4 rCur = Mat4.IDENTITY;
            if (rotZ != 0f) rCur = rCur.mul(Mat4.rotationZ(Math.toRadians(rotZ)));
            if (rotY != 0f) rCur = rCur.mul(Mat4.rotationY(Math.toRadians(rotY)));
            if (rotX != 0f) rCur = rCur.mul(Mat4.rotationX(Math.toRadians(rotX)));

            Mat4 rNext = rDeltaParent.mul(rCur);
            float[] nextEuler = extractZyxEulerDegrees(rNext);

            Vec cWorld = new Vec(worldCenter3[0], worldCenter3[1], worldCenter3[2]);
            Mat4 invParent = safeInvertAffine(mParent);
            Vec cParent = invParent.transformPosition(cWorld);
            Mat4 invLocal = safeInvertAffine(this.localMatrix());
            Vec cNode = invLocal.transformPosition(cParent);

            Vec scaledOff = new Vec(
                    (cNode.x() - pivotX) * scaleX,
                    (cNode.y() - pivotY) * scaleY,
                    (cNode.z() - pivotZ) * scaleZ);
            Vec rotOff = rNext.transformDirection(scaledOff);

            float nextPosX = cleanZero(clamp((float) (cParent.x() - pivotX - rotOff.x()), -MAX_POS, MAX_POS));
            float nextPosY = cleanZero(clamp((float) (cParent.y() - pivotY - rotOff.y()), -MAX_POS, MAX_POS));
            float nextPosZ = cleanZero(clamp((float) (cParent.z() - pivotZ - rotOff.z()), -MAX_POS, MAX_POS));

            return new Node(id, name, group, visible, locked,
                    nextPosX, nextPosY, nextPosZ,
                    nextEuler[0], nextEuler[1], nextEuler[2],
                    scaleX, scaleY, scaleZ,
                    pivotX, pivotY, pivotZ,
                    meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes,
                    collisionBoxes, doorInteractBoxes, anchorTag, doorPreset, renderLayer,
                    couplerSpec, lampSpec, glassOpacity);
        }

        /** Extracts exact ZYX Euler angles (degrees) from an orthonormal rotation matrix {@code Rz * Ry * Rx}. */
        public static float[] extractZyxEulerDegrees(Mat4 m) {
            double m20 = m.get(2, 0);
            double sinY = Math.max(-1.0, Math.min(1.0, -m20));
            double ryRad = Math.asin(sinY);
            double rxRad;
            double rzRad;
            if (Math.abs(m20) < 1.0 - 1e-10) {
                rxRad = Math.atan2(m.get(2, 1), m.get(2, 2));
                rzRad = Math.atan2(m.get(1, 0), m.get(0, 0));
            } else {
                rzRad = 0.0;
                rxRad = Math.atan2(-m.get(1, 2), m.get(1, 1));
            }
            float rx = (float) Math.toDegrees(rxRad);
            float ry = (float) Math.toDegrees(ryRad);
            float rz = (float) Math.toDegrees(rzRad);
            return new float[]{
                    Math.abs(rx) < 1e-4f ? 0f : rx,
                    Math.abs(ry) < 1e-4f ? 0f : ry,
                    Math.abs(rz) < 1e-4f ? 0f : rz
            };
        }

        /** Orthonormalizes the upper 3×3 linear part of {@code m}, preserving reflection handedness (sign of det). */
        public static Mat4 orthonormalLinear(Mat4 m) {
            if (m == null) return Mat4.IDENTITY;
            double c0x = m.get(0, 0), c0y = m.get(1, 0), c0z = m.get(2, 0);
            double c1x = m.get(0, 1), c1y = m.get(1, 1), c1z = m.get(2, 1);
            double l0 = Math.hypot(Math.hypot(c0x, c0y), c0z);
            double e0x = l0 > 1e-9 ? c0x / l0 : 1.0;
            double e0y = l0 > 1e-9 ? c0y / l0 : 0.0;
            double e0z = l0 > 1e-9 ? c0z / l0 : 0.0;

            double d10 = c1x * e0x + c1y * e0y + c1z * e0z;
            double o1x = c1x - d10 * e0x;
            double o1y = c1y - d10 * e0y;
            double o1z = c1z - d10 * e0z;
            double l1 = Math.hypot(Math.hypot(o1x, o1y), o1z);
            double e1x, e1y, e1z;
            if (l1 > 1e-9) {
                e1x = o1x / l1; e1y = o1y / l1; e1z = o1z / l1;
            } else {
                if (Math.abs(e0x) < 0.9) {
                    o1x = 0.0; o1y = -e0z; o1z = e0y;
                } else {
                    o1x = -e0z; o1y = 0.0; o1z = e0x;
                }
                double l = Math.hypot(Math.hypot(o1x, o1y), o1z);
                e1x = l > 1e-9 ? o1x / l : 0.0;
                e1y = l > 1e-9 ? o1y / l : 1.0;
                e1z = l > 1e-9 ? o1z / l : 0.0;
            }
            double e2x = e0y * e1z - e0z * e1y;
            double e2y = e0z * e1x - e0x * e1z;
            double e2z = e0x * e1y - e0y * e1x;
            if (m.determinant3x3() < 0.0) {
                e2x = -e2x; e2y = -e2y; e2z = -e2z;
            }
            return Mat4.fromAffineRows(
                    e0x, e1x, e2x, 0.0,
                    e0y, e1y, e2y, 0.0,
                    e0z, e1z, e2z, 0.0);
        }

        private static Mat4 transposeLinear(Mat4 m) {
            return Mat4.fromAffineRows(
                    m.get(0, 0), m.get(1, 0), m.get(2, 0), 0.0,
                    m.get(0, 1), m.get(1, 1), m.get(2, 1), 0.0,
                    m.get(0, 2), m.get(1, 2), m.get(2, 2), 0.0);
        }

        private static Mat4 safeInvertAffine(Mat4 m) {
            if (m == null || m == Mat4.IDENTITY) return Mat4.IDENTITY;
            try {
                return m.invertAffine();
            } catch (IllegalStateException singular) {
                return Mat4.IDENTITY;
            }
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
            h = h * 31L + renderLayer.ordinal();
            h = h * 31L + Float.floatToIntBits(glassOpacity);
            h = h * 31L + (lampSpec != null ? lampSpec.signature() : 0L);
            h = h * 31L + (couplerSpec != null ? couplerSpec.signature() : 0L);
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

    public record SceneConfig(List<Node> roots, int version) implements WorkbenchScene<CollisionBox> {
        public static final int CURRENT_VERSION = 1;
        public static final int MAX_ROOTS = ModelWorkbenchCellData.MAX_ROOTS;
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

        public boolean hasCouplerRoots() {
            for (Node r : roots) {
                if (r.nodeType() == NodeType.COUPLER) return true;
            }
            return false;
        }

        public List<Node> couplerRoots() {
            List<Node> out = new ArrayList<>();
            for (Node r : roots) {
                if (r.nodeType() == NodeType.COUPLER) out.add(r);
            }
            return out;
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
                h = h * 31L + r.collisionSignature(0);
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

        /** Normalized door progress samples used to sweep moving door bounds across external collider cells. */
        public static final float[] DOOR_SWEEP_SAMPLES = {0.0f, 0.25f, 0.5f, 0.75f, 1.0f};

        /**
         * Returns every non-anchor integer cell offset {@code (dx, dy, dz)} in {@code [-12..12]} overlapped by
         * static boxes OR moving door boxes sampled across {@link #DOOR_SWEEP_SAMPLES} ({@code 0.0..1.0}).
         */
        public Set<Cell> spannedExternalCells() {
            Set<Cell> out = new LinkedHashSet<>();
            collectExternalCellsForBoxes(staticCollisionBoxes(), out);
            if (hasDoorRoots()) {
                for (float p : DOOR_SWEEP_SAMPLES) {
                    collectExternalCellsForBoxes(doorCollisionBoxes(p), out);
                }
            }
            return out;
        }

        private static void collectExternalCellsForBoxes(List<CollisionBox> boxes, Set<Cell> out) {
            for (CollisionBox cb : boxes) {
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
        }

        /** Bridges this workbench scene into Z0 {@link CollisionProvider} at {@code anchorCell} for continuous {@code doorProgress}. */
        public CollisionProvider asCollisionProvider(Cell anchorCell, float doorProgress) {
            Objects.requireNonNull(anchorCell, "anchorCell");
            List<AABB> boxes = new ArrayList<>();
            for (CollisionBox cb : activeCollisionBoxes(doorProgress)) {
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

        /** Bridges this workbench scene into Z0 {@link CollisionProvider} at {@code anchorCell}. */
        public CollisionProvider asCollisionProvider(Cell anchorCell, boolean doorOpen) {
            return asCollisionProvider(anchorCell, doorOpen ? 1.0f : 0.0f);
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
        SceneConfig safe = scene == null ? SceneConfig.EMPTY : scene;
        return new ModelWorkbenchCellData(
                mapLimited(safe.roots(), SceneConfig.MAX_ROOTS, WorkbenchModels::toCellNode),
                safe.version(), doorOpen, spawnedColliderOffsets);
    }

    /** Converts a {@link SceneConfig} into Z0 {@link ModelWorkbenchCellData} with planned relative collider offsets. */
    public static ModelWorkbenchCellData toCellDataWithPlannedColliders(SceneConfig scene, boolean doorOpen) {
        SceneConfig safe = scene == null ? SceneConfig.EMPTY : scene;
        List<Cell> offsets = WorkbenchColliderPlanner.plan(safe).spawnedColliderOffsets();
        return toCellData(safe, doorOpen, offsets);
    }

    /** Converts a Z0 {@link ModelWorkbenchCellData} payload back into a pure {@link SceneConfig}. */
    public static SceneConfig fromCellData(ModelWorkbenchCellData cellData) {
        return fromCellData(cellData, false);
    }

    /** Network callers reject over-deep trees. Editor imports may truncate them at the depth limit. */
    public static SceneConfig fromCellData(ModelWorkbenchCellData cellData, boolean strictDepth) {
        if (cellData == null) return SceneConfig.EMPTY;
        int version = cellData.version() <= ModelWorkbenchCellData.LATEST_WIRE_VERSION
                ? SceneConfig.CURRENT_VERSION : cellData.version();
        return new SceneConfig(mapLimited(cellData.roots(), SceneConfig.MAX_ROOTS,
                node -> fromCellNode(node, 0, strictDepth)), version);
    }

    private static <T, R> List<R> mapLimited(List<T> source, int limit, Function<T, R> mapper) {
        if (source.isEmpty()) return List.of();
        int count = Math.min(source.size(), limit);
        List<R> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) result.add(mapper.apply(source.get(i)));
        return result;
    }

    public static ModelWorkbenchCellData.WorkbenchNode toCellNode(Node node) {
        return toCellNode(node, 0);
    }

    /** Write an embedded subtree with only the depth budget remaining at its insertion point. */
    public static ModelWorkbenchCellData.WorkbenchNode toCellNode(Node n, int depth) {
        Objects.requireNonNull(n, "node");
        if (depth < 0 || depth > Node.MAX_DEPTH) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
        List<ModelWorkbenchCellData.WorkbenchNode> children = depth == Node.MAX_DEPTH ? List.of()
                : mapLimited(n.children(), Node.MAX_CHILDREN, child -> toCellNode(child, depth + 1));
        ModelWorkbenchCellData.DoorPreset cellPreset = (n.nodeType() == NodeType.DOOR && n.doorPreset() != null)
                ? toCellDoorPreset(n.doorPreset())
                : null;
        ModelWorkbenchCellData.CouplerSpec cellCoupler = (n.nodeType() == NodeType.COUPLER && n.couplerSpec() != null)
                ? toCellCouplerSpec(n.couplerSpec())
                : null;
        return new ModelWorkbenchCellData.WorkbenchNode(
                n.id(), n.name(), n.group(), n.visible(), n.locked(),
                n.posX(), n.posY(), n.posZ(),
                n.rotX(), n.rotY(), n.rotZ(),
                n.scaleX(), n.scaleY(), n.scaleZ(),
                n.pivotX(), n.pivotY(), n.pivotZ(),
                n.meshHash(), n.textureHash(), n.sourceFormat(),
                children, toCellNodeType(n.nodeType()), n.doorDurationTicks(),
                mapLimited(n.doorKeyframes(), Node.MAX_KEYFRAMES, WorkbenchModels::toCellKeyframe),
                mapLimited(n.collisionBoxes(), Node.MAX_COLLISION_BOXES, WorkbenchModels::toCellCollisionBox),
                mapLimited(n.doorInteractBoxes(), Node.MAX_COLLISION_BOXES, WorkbenchModels::toCellCollisionBox),
                cellPreset,
                toCellRenderLayer(n.renderLayer()), cellCoupler, toCellLampSpec(n.lampSpec()), n.glassOpacity());
    }

    public static Node fromCellNode(ModelWorkbenchCellData.WorkbenchNode node) {
        return fromCellNode(node, false);
    }

    public static Node fromCellNode(ModelWorkbenchCellData.WorkbenchNode node, boolean strictDepth) {
        return fromCellNode(Objects.requireNonNull(node, "node"), 0, strictDepth);
    }

    private static Node fromCellNode(ModelWorkbenchCellData.WorkbenchNode n, int depth, boolean strictDepth) {
        if (strictDepth && depth == Node.MAX_DEPTH && !n.children().isEmpty()) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
        List<Node> children = depth == Node.MAX_DEPTH ? List.of()
                : mapLimited(n.children(), Node.MAX_CHILDREN, child -> fromCellNode(child, depth + 1, strictDepth));
        DoorPreset preset = (n.nodeType() == ModelWorkbenchCellData.NodeType.DOOR && n.doorPreset() != null)
                ? fromCellDoorPreset(n.doorPreset())
                : null;
        CouplerSpec coupler = (n.nodeType() == ModelWorkbenchCellData.NodeType.COUPLER && n.couplerSpec() != null)
                ? fromCellCouplerSpec(n.couplerSpec())
                : null;
        return new Node(
                n.id(), n.name(), n.group(), n.visible(), n.locked(),
                n.posX(), n.posY(), n.posZ(),
                n.rotX(), n.rotY(), n.rotZ(),
                n.scaleX(), n.scaleY(), n.scaleZ(),
                n.pivotX(), n.pivotY(), n.pivotZ(),
                n.meshHash(), n.textureHash(), n.sourceFormat(),
                children, fromCellNodeType(n.nodeType()), n.doorDurationTicks(),
                mapLimited(n.doorKeyframes(), Node.MAX_KEYFRAMES, WorkbenchModels::fromCellKeyframe),
                mapLimited(n.collisionBoxes(), Node.MAX_COLLISION_BOXES, WorkbenchModels::fromCellCollisionBox),
                mapLimited(n.doorInteractBoxes(), Node.MAX_COLLISION_BOXES, WorkbenchModels::fromCellCollisionBox),
                AnchorTag.NONE, preset,
                fromCellRenderLayer(n.renderLayer()), coupler, fromCellLampSpec(n.lampSpec()), n.glassOpacity());
    }

    public static ModelWorkbenchCellData.RenderLayer toCellRenderLayer(RenderLayer layer) {
        if (layer == null) return ModelWorkbenchCellData.RenderLayer.AUTO;
        return switch (layer) {
            case AUTO -> ModelWorkbenchCellData.RenderLayer.AUTO;
            case OPAQUE -> ModelWorkbenchCellData.RenderLayer.OPAQUE;
            case CUTOUT -> ModelWorkbenchCellData.RenderLayer.CUTOUT;
            case GLASS -> ModelWorkbenchCellData.RenderLayer.GLASS;
        };
    }

    public static RenderLayer fromCellRenderLayer(ModelWorkbenchCellData.RenderLayer layer) {
        if (layer == null) return RenderLayer.AUTO;
        return switch (layer) {
            case AUTO -> RenderLayer.AUTO;
            case OPAQUE -> RenderLayer.OPAQUE;
            case CUTOUT -> RenderLayer.CUTOUT;
            case GLASS -> RenderLayer.GLASS;
        };
    }

    public static ModelWorkbenchCellData.DoorPreset toCellDoorPreset(DoorPreset preset) {
        if (preset == null) return null;
        return new ModelWorkbenchCellData.DoorPreset(
                toCellDoorMotionType(preset.motionType()),
                toCellDoorDirection(preset.moveDirection()),
                toCellDoorDirection(preset.outwardDirection()));
    }

    public static DoorPreset fromCellDoorPreset(ModelWorkbenchCellData.DoorPreset preset) {
        if (preset == null) return null;
        return new DoorPreset(
                fromCellDoorMotionType(preset.motionType()),
                fromCellDoorDirection(preset.moveDirection()),
                fromCellDoorDirection(preset.outwardDirection()));
    }

    public static ModelWorkbenchCellData.DoorMotionType toCellDoorMotionType(DoorMotionType type) {
        if (type == null) return ModelWorkbenchCellData.DoorMotionType.SLIDING;
        return switch (type) {
            case PLUG -> ModelWorkbenchCellData.DoorMotionType.PLUG;
            case SLIDING -> ModelWorkbenchCellData.DoorMotionType.SLIDING;
            case FOLDING -> ModelWorkbenchCellData.DoorMotionType.FOLDING;
        };
    }

    public static DoorMotionType fromCellDoorMotionType(ModelWorkbenchCellData.DoorMotionType type) {
        if (type == null) return DoorMotionType.SLIDING;
        return switch (type) {
            case PLUG -> DoorMotionType.PLUG;
            case SLIDING -> DoorMotionType.SLIDING;
            case FOLDING -> DoorMotionType.FOLDING;
        };
    }

    public static ModelWorkbenchCellData.DoorDirection toCellDoorDirection(DoorDirection dir) {
        if (dir == null) return ModelWorkbenchCellData.DoorDirection.POS_X;
        return switch (dir) {
            case POS_X -> ModelWorkbenchCellData.DoorDirection.POS_X;
            case NEG_X -> ModelWorkbenchCellData.DoorDirection.NEG_X;
            case POS_Y -> ModelWorkbenchCellData.DoorDirection.POS_Y;
            case NEG_Y -> ModelWorkbenchCellData.DoorDirection.NEG_Y;
            case POS_Z -> ModelWorkbenchCellData.DoorDirection.POS_Z;
            case NEG_Z -> ModelWorkbenchCellData.DoorDirection.NEG_Z;
        };
    }

    public static DoorDirection fromCellDoorDirection(ModelWorkbenchCellData.DoorDirection dir) {
        if (dir == null) return DoorDirection.POS_X;
        return switch (dir) {
            case POS_X -> DoorDirection.POS_X;
            case NEG_X -> DoorDirection.NEG_X;
            case POS_Y -> DoorDirection.POS_Y;
            case NEG_Y -> DoorDirection.NEG_Y;
            case POS_Z -> DoorDirection.POS_Z;
            case NEG_Z -> DoorDirection.NEG_Z;
        };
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
        if (type == null) return ModelWorkbenchCellData.NodeType.STATIC;
        return switch (type) {
            case DOOR -> ModelWorkbenchCellData.NodeType.DOOR;
            case COUPLER -> ModelWorkbenchCellData.NodeType.COUPLER;
            case STATIC -> ModelWorkbenchCellData.NodeType.STATIC;
        };
    }

    public static NodeType fromCellNodeType(ModelWorkbenchCellData.NodeType type) {
        if (type == null) return NodeType.STATIC;
        return switch (type) {
            case DOOR -> NodeType.DOOR;
            case COUPLER -> NodeType.COUPLER;
            case STATIC -> NodeType.STATIC;
        };
    }

    public static ModelWorkbenchCellData.CouplerSpec toCellCouplerSpec(CouplerSpec spec) {
        if (spec == null) return null;
        return new ModelWorkbenchCellData.CouplerSpec(
                spec.couplerModelId(), spec.facing(),
                spec.pivotX(), spec.pivotY(), spec.pivotZ(),
                spec.contactX(), spec.contactY(), spec.contactZ(),
                spec.maxExtension());
    }

    public static CouplerSpec fromCellCouplerSpec(ModelWorkbenchCellData.CouplerSpec spec) {
        if (spec == null) return null;
        return new CouplerSpec(
                spec.couplerModelId(), spec.facing(),
                spec.pivotX(), spec.pivotY(), spec.pivotZ(),
                spec.contactX(), spec.contactY(), spec.contactZ(),
                spec.maxExtension());
    }

    public static ModelWorkbenchCellData.LampMode toCellLampMode(LampMode mode) {
        if (mode == null) return ModelWorkbenchCellData.LampMode.OFF;
        return switch (mode) {
            case ALWAYS -> ModelWorkbenchCellData.LampMode.ALWAYS;
            case HEADLIGHT -> ModelWorkbenchCellData.LampMode.HEADLIGHT;
            case TAILLIGHT -> ModelWorkbenchCellData.LampMode.TAILLIGHT;
            case OFF -> ModelWorkbenchCellData.LampMode.OFF;
        };
    }

    public static LampMode fromCellLampMode(ModelWorkbenchCellData.LampMode mode) {
        if (mode == null) return LampMode.OFF;
        return switch (mode) {
            case ALWAYS -> LampMode.ALWAYS;
            case HEADLIGHT -> LampMode.HEADLIGHT;
            case TAILLIGHT -> LampMode.TAILLIGHT;
            case OFF -> LampMode.OFF;
        };
    }

    public static ModelWorkbenchCellData.LampSpec toCellLampSpec(LampSpec spec) {
        if (spec == null) return ModelWorkbenchCellData.LampSpec.NONE;
        return new ModelWorkbenchCellData.LampSpec(toCellLampMode(spec.mode()), spec.intensity());
    }

    public static LampSpec fromCellLampSpec(ModelWorkbenchCellData.LampSpec spec) {
        if (spec == null) return LampSpec.NONE;
        return new LampSpec(fromCellLampMode(spec.mode()), spec.intensity());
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
