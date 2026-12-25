package willow.train.hexie.custom.workbench;

import static willow.train.hexie.base.space.payload.WorkbenchScene.mapped;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.space.payload.WorkbenchPose;
import willow.train.hexie.base.space.payload.WorkbenchPose.Placement;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorOrientation;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/**
 * Places editor roots, saved workbenches and relative colliders about the anchor block.
 * The horizontal centre (0.5, 0.5) is the origin in node space. Only roots change pose.
 */
public final class WorkbenchTransform {
    private WorkbenchTransform() {}

    /** Horizontal clockwise 90-degree rotation steps matching Minecraft {@code Rotation} and {@link Face}. */
    public enum Rotation90 {
        NONE(0),
        CW_90(1),
        CW_180(2),
        CW_270(3);

        private final int cwSteps;

        Rotation90(int cwSteps) {
            this.cwSteps = cwSteps;
        }

        public int cwSteps() {
            return cwSteps;
        }

        public Rotation90 inverse() {
            return fromCwSteps(4 - cwSteps);
        }

        public Face toFacing() {
            return switch (this) {
                case CW_90 -> Face.EAST;
                case CW_180 -> Face.SOUTH;
                case CW_270 -> Face.WEST;
                default -> Face.NORTH;
            };
        }

        public static Rotation90 fromCwSteps(int steps) {
            return switch (CellPayload.normalizeQuarterTurns(steps)) {
                case 1 -> CW_90;
                case 2 -> CW_180;
                case 3 -> CW_270;
                default -> NONE;
            };
        }

        /** Maps canonical horizontal facing ({@code NORTH=0, EAST=1, SOUTH=2, WEST=3}) to clockwise steps. */
        public static Rotation90 fromFacing(Face facing) {
            if (facing == null) return NONE;
            return switch (facing) {
                case EAST -> CW_90;
                case SOUTH -> CW_180;
                case WEST -> CW_270;
                default -> NONE;
            };
        }
    }

    /**
     * Horizontal mirror axis matching Minecraft {@code Mirror} and {@code FreePlaceConfig.MirrorMode} verbatim:
     * <ul>
     *   <li>{@link #LEFT_RIGHT}: mirrors across XY plane (flips Z: North &lt;-&gt; South, {@code z' = 1 - z}).</li>
     *   <li>{@link #FRONT_BACK}: mirrors across YZ plane (flips X: East &lt;-&gt; West, {@code x' = 1 - x}).</li>
     * </ul>
     */
    public enum MirrorAxis {
        NONE,
        LEFT_RIGHT,
        FRONT_BACK
    }

    // ==================== SceneConfig Transforms ====================

    /** Apply only the differences between the copied block's reference and its new placement. */
    public static SceneConfig forPlacement(SceneConfig scene, AnchorOrientation source, AnchorOrientation destination) {
        // The lateral axis belongs to the source facing, before applying the turn.
        MirrorAxis mirror = MirrorAxis.NONE;
        if (source.mirrorEnabled() && source.rightSide() != destination.rightSide()) {
            mirror = source.facing().dx() == 0 ? MirrorAxis.FRONT_BACK : MirrorAxis.LEFT_RIGHT;
        }
        int turns = source.facingEnabled()
                ? Rotation90.fromFacing(destination.facing()).cwSteps() - Rotation90.fromFacing(source.facing()).cwSteps()
                : 0;
        SceneConfig placed = transform(scene, mirror, turns);
        return source.halfEnabled() && source.topHalf() != destination.topHalf() ? flipVertical(placed) : placed;
    }

    public static SceneConfig rotate(SceneConfig scene, Rotation90 rot) {
        return rotate(scene, rot == null ? 0 : rot.cwSteps());
    }

    public static SceneConfig rotate(SceneConfig scene, Face targetFacing) {
        return rotate(scene, Rotation90.fromFacing(targetFacing));
    }

    public static SceneConfig rotate(SceneConfig scene, int cwQuarterTurns) {
        if (scene == null) return SceneConfig.EMPTY;
        int s = CellPayload.normalizeQuarterTurns(cwQuarterTurns);
        if (s == 0 || scene.roots().isEmpty()) return scene;
        return new SceneConfig(mapped(scene.roots(), root -> rotateNodeRoot(root, s)), scene.version());
    }

    public static SceneConfig mirror(SceneConfig scene, MirrorAxis mirror) {
        if (scene == null) return SceneConfig.EMPTY;
        if (mirror == null || mirror == MirrorAxis.NONE || scene.roots().isEmpty()) return scene;
        return new SceneConfig(mapped(scene.roots(), root -> mirrorNodeRoot(root, mirror)), scene.version());
    }

    /**
     * Transforms a {@link SceneConfig} by applying {@code mirror} FIRST, then clockwise Y-rotation {@code rot}
     * (matching Minecraft {@code StructureTemplate}, {@code FreePlaceConfig}, and {@code TemplateStickers}).
     */
    public static SceneConfig transform(SceneConfig scene, MirrorAxis mirror, Rotation90 rot) {
        return transform(scene, mirror, rot == null ? 0 : rot.cwSteps());
    }

    /** Applies {@code mirror} FIRST, then {@code cwQuarterTurns} clockwise 90-degree steps around Y. */
    public static SceneConfig transform(SceneConfig scene, MirrorAxis mirror, int cwQuarterTurns) {
        SceneConfig mirrored = mirror(scene, mirror);
        return rotate(mirrored, cwQuarterTurns);
    }

    // ==================== Z0 ModelWorkbenchCellData Transforms ====================

    public static ModelWorkbenchCellData rotate(ModelWorkbenchCellData cell, Rotation90 rot) {
        return rotate(cell, rot == null ? 0 : rot.cwSteps());
    }

    public static ModelWorkbenchCellData rotate(ModelWorkbenchCellData cell, Face targetFacing) {
        return rotate(cell, Rotation90.fromFacing(targetFacing));
    }

    public static ModelWorkbenchCellData rotate(ModelWorkbenchCellData cell, int cwQuarterTurns) {
        return cell == null ? ModelWorkbenchCellData.EMPTY : cell.rotateCW(cwQuarterTurns);
    }

    public static ModelWorkbenchCellData mirror(ModelWorkbenchCellData cell, MirrorAxis mirror) {
        if (cell == null) return ModelWorkbenchCellData.EMPTY;
        if (mirror == null || mirror == MirrorAxis.NONE) return cell;
        return new ModelWorkbenchCellData(mapped(cell.roots(), root -> mirrorCellNodeRoot(root, mirror)),
                cell.version(), cell.doorOpen(), mapped(cell.spawnedColliderOffsets(), off -> mirrorRelativeAnchor(off, mirror)));
    }

    /** Applies {@code mirror} FIRST, then clockwise Y-rotation {@code rot} to a Z0 {@link ModelWorkbenchCellData}. */
    public static ModelWorkbenchCellData transform(ModelWorkbenchCellData cell, MirrorAxis mirror, Rotation90 rot) {
        return transform(cell, mirror, rot == null ? 0 : rot.cwSteps());
    }

    /** Applies {@code mirror} FIRST, then {@code cwQuarterTurns} CW Y-rotation to a Z0 {@link ModelWorkbenchCellData}. */
    public static ModelWorkbenchCellData transform(ModelWorkbenchCellData cell, MirrorAxis mirror, int cwQuarterTurns) {
        return rotate(mirror(cell, mirror), cwQuarterTurns);
    }

    // ==================== Z0 WorkbenchColliderCellData Transforms ====================

    public static WorkbenchColliderCellData rotate(WorkbenchColliderCellData cell, Rotation90 rot) {
        return rotate(cell, rot == null ? 0 : rot.cwSteps());
    }

    public static WorkbenchColliderCellData rotate(WorkbenchColliderCellData cell, int cwQuarterTurns) {
        if (cell == null) return WorkbenchColliderCellData.EMPTY;
        int s = CellPayload.normalizeQuarterTurns(cwQuarterTurns);
        return s == 0 ? cell : cell.rotateCW(s);
    }

    public static WorkbenchColliderCellData mirror(WorkbenchColliderCellData cell, MirrorAxis mirror) {
        if (cell == null) return WorkbenchColliderCellData.EMPTY;
        if (mirror == null || mirror == MirrorAxis.NONE) return cell;
        Optional<Cell> nextAnchor = cell.anchorOffset().map(off -> mirrorRelativeAnchor(off, mirror));
        return new WorkbenchColliderCellData(
                nextAnchor,
                mapped(cell.staticBoxes(), b -> mirrorLocalAabb(b, mirror)),
                mapped(cell.doorBoxes(), b -> mirrorLocalAabb(b, mirror)));
    }

    /** Applies {@code mirror} FIRST, then clockwise Y-rotation {@code rot} to a Z0 {@link WorkbenchColliderCellData}. */
    public static WorkbenchColliderCellData transform(WorkbenchColliderCellData cell, MirrorAxis mirror, Rotation90 rot) {
        return transform(cell, mirror, rot == null ? 0 : rot.cwSteps());
    }

    /** Applies {@code mirror} FIRST, then {@code cwQuarterTurns} CW Y-rotation to a Z0 {@link WorkbenchColliderCellData}. */
    public static WorkbenchColliderCellData transform(WorkbenchColliderCellData cell, MirrorAxis mirror, int cwQuarterTurns) {
        return rotate(mirror(cell, mirror), cwQuarterTurns);
    }

    // ==================== Root Node, Keyframe & CollisionBox Transforms ====================

    /**
     * Exact in-place CW Y-rotation of a top-level {@link Node}:
     * preserves {@code pivot}, {@code scale}, {@code nodeType}, {@code doorDurationTicks}, and child transforms
     * while transforming {@code pos' = R_y(pos + pivot) - pivot}, {@code R_ZYX' = R_y * R_ZYX},
     * all door keyframes via Y-conjugation, and all anchor-space collision boxes around {@code (0.5, 0.5)}.
     */
    public static Node rotateNodeRoot(Node root, int cwQuarterTurns) {
        Objects.requireNonNull(root, "root");
        int s = CellPayload.normalizeQuarterTurns(cwQuarterTurns);
        if (s == 0) return root;
        return placed(root, WorkbenchPose.rotateRoot(root, s), root.anchorTag(),
                root.isDoor() ? root.doorPreset().rotateCW(s) : root.doorPreset(),
                root.couplerSpec() == null ? null : root.couplerSpec().rotateCW(s),
                mapped(root.doorKeyframes(), k -> rotateKeyframe(k, s)), box -> rotateCollisionBox(box, s));
    }

    /**
     * Translates a top-level root node and all its anchor-space boxes by {@code (dx, dy, dz)}
     * and strips its transient {@link WorkbenchModels.AnchorTag}. Used when splitting an anchor-tagged
     * root group into a new {@code model_workbench} block at {@code origPos + (-dx, -dy, -dz)}.
     */
    public static Node translateNodeRoot(Node root, float dx, float dy, float dz) {
        Objects.requireNonNull(root, "root");
        var pose = new Placement(cleanZero(root.posX() + dx), cleanZero(root.posY() + dy), cleanZero(root.posZ() + dz),
                root.rotX(), root.rotY(), root.rotZ(), root.scaleX(), root.scaleY(), root.scaleZ());
        return placed(root, pose, WorkbenchModels.AnchorTag.NONE, root.doorPreset(),
                root.couplerSpec() == null ? null : root.couplerSpec().translated(dx, dy, dz),
                root.doorKeyframes(), box -> box.translated(dx, dy, dz));
    }

    /**
     * Vertically flips an entire {@link SceneConfig} around block mid-plane {@code y = 0.5}
     * ({@code y' = 1 - y}), used when placing a copied workbench block with opposite {@code HALF} (TOP vs BOTTOM).
     */
    public static SceneConfig flipVertical(SceneConfig scene) {
        if (scene == null || scene.roots().isEmpty()) return scene == null ? SceneConfig.EMPTY : scene;
        return new SceneConfig(mapped(scene.roots(), WorkbenchTransform::flipVerticalNodeRoot), scene.version());
    }

    public static Node flipVerticalNodeRoot(Node root) {
        Objects.requireNonNull(root, "root");
        // F_Y = T(0, 1, 0) * diag(1, -1, 1):
        // F_Y * T(pos+piv) * Rz(rz) Ry(ry) Rx(rx) * S(sx,sy,sz) * T(-piv)
        //   = T(px+vx, 1 - py - vy, pz+vz) * Rz(-rz) Ry(+ry) Rx(-rx) * S(sx, -sy, sz) * T(-piv)
        float nextPosY = cleanZero(1.0f - root.posY() - 2.0f * root.pivotY());
        var pose = new Placement(root.posX(), nextPosY, root.posZ(),
                cleanZero(-root.rotX()), cleanZero(root.rotY()), cleanZero(-root.rotZ()),
                root.scaleX(), cleanZero(-root.scaleY()), root.scaleZ());
        return placed(root, pose, WorkbenchModels.AnchorTag.NONE,
                root.isDoor() ? root.doorPreset().flipVertical() : root.doorPreset(),
                root.couplerSpec() == null ? null : root.couplerSpec().flipVertical(),
                mapped(root.doorKeyframes(), kf -> new Keyframe(kf.time(),
                        cleanZero(kf.posX()), cleanZero(-kf.posY()), cleanZero(kf.posZ()),
                        cleanZero(-kf.rotX()), cleanZero(kf.rotY()), cleanZero(-kf.rotZ()))),
                cb -> new CollisionBox(cb.id(), cb.name(),
                        cb.minX(), cleanZero(1f - cb.maxY()), cb.minZ(),
                        cb.maxX(), cleanZero(1f - cb.minY()), cb.maxZ(), cb.enabled()));
    }

    /** Reflect a root about the anchor centre, preserving its local pivot and child transforms. */
    public static Node mirrorNodeRoot(Node root, MirrorAxis mirror) {
        Objects.requireNonNull(root, "root");
        if (mirror == null || mirror == MirrorAxis.NONE) return root;
        boolean x = mirror == MirrorAxis.FRONT_BACK;
        var preset = root.doorPreset();
        var coupler = root.couplerSpec();
        if (root.isDoor()) preset = x ? preset.mirrorX() : preset.mirrorZ();
        if (coupler != null) coupler = x ? coupler.mirrorX() : coupler.mirrorZ();
        return placed(root, WorkbenchPose.mirrorRoot(root, x), root.anchorTag(), preset, coupler,
                mapped(root.doorKeyframes(), k -> mirrorKeyframe(k, mirror)), box -> mirrorCollisionBox(box, mirror));
    }

    private static Node placed(Node root, Placement pose, WorkbenchModels.AnchorTag anchor,
                               WorkbenchModels.DoorPreset door, WorkbenchModels.CouplerSpec coupler,
                               List<Keyframe> frames, UnaryOperator<CollisionBox> boxes) {
        return new Node(root.id(), root.name(), root.group(), root.visible(), root.locked(),
                pose.x(), pose.y(), pose.z(), pose.rx(), pose.ry(), pose.rz(), pose.sx(), pose.sy(), pose.sz(),
                root.pivotX(), root.pivotY(), root.pivotZ(), root.meshHash(), root.textureHash(), root.sourceFormat(),
                root.transformChildBoxes(boxes), root.nodeType(), root.doorDurationTicks(), frames,
                mapped(root.collisionBoxes(), boxes), List.of(), anchor, door, root.renderLayer(),
                coupler, root.lampSpec(), root.glassOpacity());
    }

    public static Keyframe rotateKeyframe(Keyframe kf, int cwQuarterTurns) {
        Objects.requireNonNull(kf, "kf");
        return WorkbenchPose.rotateFrame(kf, cwQuarterTurns, Keyframe::new);
    }

    public static Keyframe mirrorKeyframe(Keyframe kf, MirrorAxis mirror) {
        Objects.requireNonNull(kf, "kf");
        if (mirror == null || mirror == MirrorAxis.NONE) return kf;
        return WorkbenchPose.mirrorFrame(kf, mirror == MirrorAxis.FRONT_BACK, Keyframe::new);
    }

    /**
     * Rotates an anchor-space {@link CollisionBox} CW around block center {@code (0.5, y, 0.5)}:
     * {@code x' = 1 - z, z' = x} per 90-degree step, preserving {@code min <= max}.
     */
    public static CollisionBox rotateCollisionBox(CollisionBox box, int cwQuarterTurns) {
        Objects.requireNonNull(box, "box");
        int s = CellPayload.normalizeQuarterTurns(cwQuarterTurns);
        if (s == 0) return box;
        return box.withBounds(box.rotatedBounds(s));
    }

    /** Mirrors an anchor-space {@link CollisionBox} around block center {@code (0.5, y, 0.5)}. */
    public static CollisionBox mirrorCollisionBox(CollisionBox box, MirrorAxis mirror) {
        Objects.requireNonNull(box, "box");
        if (mirror == null || mirror == MirrorAxis.NONE) return box;
        return box.withBounds(box.mirroredBounds(mirror == MirrorAxis.FRONT_BACK));
    }

    // ==================== Relative Cell & Local AABB Transforms ====================

    public static Cell rotateRelativeAnchor(Cell relOffset, Rotation90 rot) {
        return rotateRelativeAnchor(relOffset, rot == null ? 0 : rot.cwSteps());
    }

    /** Rotates a relative integer cell offset {@code (dx, dy, dz)} CW around origin {@code (0, 0, 0)}. */
    public static Cell rotateRelativeAnchor(Cell relOffset, int cwQuarterTurns) {
        Objects.requireNonNull(relOffset, "relOffset");
        int s = CellPayload.normalizeQuarterTurns(cwQuarterTurns);
        return switch (s) {
            case 1 -> new Cell(-relOffset.z(), relOffset.y(), relOffset.x());
            case 2 -> new Cell(-relOffset.x(), relOffset.y(), -relOffset.z());
            case 3 -> new Cell(relOffset.z(), relOffset.y(), -relOffset.x());
            default -> relOffset;
        };
    }

    /** Mirrors a relative integer cell offset {@code (dx, dy, dz)} across the horizontal plane through {@code (0, 0, 0)}. */
    public static Cell mirrorRelativeAnchor(Cell relOffset, MirrorAxis mirror) {
        Objects.requireNonNull(relOffset, "relOffset");
        if (mirror == null || mirror == MirrorAxis.NONE) return relOffset;
        return mirror == MirrorAxis.FRONT_BACK
                ? new Cell(-relOffset.x(), relOffset.y(), relOffset.z())
                : new Cell(relOffset.x(), relOffset.y(), -relOffset.z());
    }

    /** Applies {@code mirror} FIRST, then clockwise Y-rotation {@code rot} to a relative cell offset. */
    public static Cell transformRelativeAnchor(Cell relOffset, MirrorAxis mirror, Rotation90 rot) {
        return transformRelativeAnchor(relOffset, mirror, rot == null ? 0 : rot.cwSteps());
    }

    /** Applies {@code mirror} FIRST, then {@code cwQuarterTurns} CW Y-rotation to a relative cell offset. */
    public static Cell transformRelativeAnchor(Cell relOffset, MirrorAxis mirror, int cwQuarterTurns) {
        return rotateRelativeAnchor(mirrorRelativeAnchor(relOffset, mirror), cwQuarterTurns);
    }

    /** Rotates a cell-local {@link AABB} in {@code [0, 1]^3} CW around {@code (0.5, y, 0.5)}. */
    public static AABB rotateLocalAabb(AABB box, int cwQuarterTurns) {
        Objects.requireNonNull(box, "box");
        Rotation90 r = Rotation90.fromCwSteps(cwQuarterTurns);
        return r == Rotation90.NONE ? box : BlockRotation.rotate(box, r.toFacing());
    }

    /** Mirrors a cell-local {@link AABB} in {@code [0, 1]^3} around {@code (0.5, y, 0.5)}. */
    public static AABB mirrorLocalAabb(AABB box, MirrorAxis mirror) {
        Objects.requireNonNull(box, "box");
        if (mirror == null || mirror == MirrorAxis.NONE) return box;
        if (mirror == MirrorAxis.FRONT_BACK) {
            return new AABB(
                    cleanZero(1.0 - box.maxX()), box.minY(), box.minZ(),
                    cleanZero(1.0 - box.minX()), box.maxY(), box.maxZ());
        }
        return new AABB(
                box.minX(), box.minY(), cleanZero(1.0 - box.maxZ()),
                box.maxX(), box.maxY(), cleanZero(1.0 - box.minZ()));
    }

    private static ModelWorkbenchCellData.WorkbenchNode mirrorCellNodeRoot(
            ModelWorkbenchCellData.WorkbenchNode root, MirrorAxis mirror) {
        boolean x = mirror == MirrorAxis.FRONT_BACK;
        var pose = WorkbenchPose.mirrorRoot(root, x);
        var door = root.doorPreset();
        var coupler = root.couplerSpec();
        if (door != null) door = x ? door.mirrorX() : door.mirrorZ();
        if (coupler != null) coupler = x ? coupler.mirrorX() : coupler.mirrorZ();
        UnaryOperator<ModelWorkbenchCellData.CollisionBox> boxes = b -> b.withBounds(b.mirroredBounds(x));
        return new ModelWorkbenchCellData.WorkbenchNode(root.id(), root.name(), root.group(), root.visible(), root.locked(),
                pose.x(), pose.y(), pose.z(), pose.rx(), pose.ry(), pose.rz(), pose.sx(), pose.sy(), pose.sz(),
                root.pivotX(), root.pivotY(), root.pivotZ(), root.meshHash(), root.textureHash(), root.sourceFormat(),
                root.transformChildBoxes(boxes), root.nodeType(), root.doorDurationTicks(),
                mapped(root.doorKeyframes(), k -> WorkbenchPose.mirrorFrame(k, x, ModelWorkbenchCellData.DoorKeyframe::new)),
                mapped(root.collisionBoxes(), boxes), List.of(), door, root.renderLayer(),
                coupler, root.lampSpec(), root.glassOpacity());
    }

    private static float cleanZero(float v) {
        return v == 0.0f ? 0.0f : v;
    }

    private static double cleanZero(double v) {
        return v == 0.0 ? 0.0 : v;
    }
}
