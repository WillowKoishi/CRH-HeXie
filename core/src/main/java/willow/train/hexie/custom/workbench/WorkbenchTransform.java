package willow.train.hexie.custom.workbench;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/**
 * Pure-Java in-place spatial transforms (horizontal 90-degree rotation &amp; mirror) for Model Workbench
 * scene hierarchies, door keyframes, anchor-space collision boxes, Z0 {@link ModelWorkbenchCellData},
 * Z0 {@link WorkbenchColliderCellData}, and relative {@code wb_anchor} cell offsets.
 *
 * <p><strong>Architectural invariant (fixes {@code [P0-3]}):</strong>
 * NEVER uses SNBT/regex mutation and NEVER wraps rotated roots inside a synthetic {@code STATIC}
 * {@code "rotated"} parent group. Every top-level root node is transformed directly in place around
 * anchor block horizontal center {@code (0.5, y, 0.5)} (which is origin {@code (0, y, 0)} in node space),
 * preserving {@code NodeType.DOOR}, {@code doorDurationTicks}, keyframe smoothstep motion, and
 * cross-block {@code CollisionBox}es identically across all orientations.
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
        List<Node> nextRoots = new ArrayList<>(scene.roots().size());
        for (Node root : scene.roots()) {
            nextRoots.add(rotateNodeRoot(root, s));
        }
        return new SceneConfig(nextRoots, scene.version());
    }

    public static SceneConfig mirror(SceneConfig scene, MirrorAxis mirror) {
        if (scene == null) return SceneConfig.EMPTY;
        if (mirror == null || mirror == MirrorAxis.NONE || scene.roots().isEmpty()) return scene;
        List<Node> nextRoots = new ArrayList<>(scene.roots().size());
        for (Node root : scene.roots()) {
            nextRoots.add(mirrorNodeRoot(root, mirror));
        }
        return new SceneConfig(nextRoots, scene.version());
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
        if (cell == null) return ModelWorkbenchCellData.EMPTY;
        int s = CellPayload.normalizeQuarterTurns(cwQuarterTurns);
        if (s == 0) return cell;
        List<ModelWorkbenchCellData.WorkbenchNode> nextRoots = new ArrayList<>(cell.roots().size());
        for (ModelWorkbenchCellData.WorkbenchNode root : cell.roots()) {
            nextRoots.add(rotateCellNodeRoot(root, s));
        }
        List<Cell> nextOffsets = rotateRelativeOffsets(cell.spawnedColliderOffsets(), s);
        return new ModelWorkbenchCellData(nextRoots, cell.version(), cell.doorOpen(), nextOffsets);
    }

    public static ModelWorkbenchCellData mirror(ModelWorkbenchCellData cell, MirrorAxis mirror) {
        if (cell == null) return ModelWorkbenchCellData.EMPTY;
        if (mirror == null || mirror == MirrorAxis.NONE) return cell;
        List<ModelWorkbenchCellData.WorkbenchNode> nextRoots = new ArrayList<>(cell.roots().size());
        for (ModelWorkbenchCellData.WorkbenchNode root : cell.roots()) {
            nextRoots.add(mirrorCellNodeRoot(root, mirror));
        }
        List<Cell> nextOffsets = mirrorRelativeOffsets(cell.spawnedColliderOffsets(), mirror);
        return new ModelWorkbenchCellData(nextRoots, cell.version(), cell.doorOpen(), nextOffsets);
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
                mirrorLocalAabbs(cell.staticBoxes(), mirror),
                mirrorLocalAabbs(cell.doorBoxes(), mirror));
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

        float ox = root.posX() + root.pivotX();
        float oy = root.posY() + root.pivotY();
        float oz = root.posZ() + root.pivotZ();
        float[] rOrig = rotateVec3CW(ox, oy, oz, s);
        float nextPosX = cleanZero(rOrig[0] - root.pivotX());
        float nextPosY = cleanZero(rOrig[1] - root.pivotY());
        float nextPosZ = cleanZero(rOrig[2] - root.pivotZ());
        float[] nextRot = leftRotateZyxEulerCW(root.rotX(), root.rotY(), root.rotZ(), s);

        List<Keyframe> nextKfs = rotateKeyframes(root.doorKeyframes(), s);
        List<CollisionBox> nextBoxes = rotateCollisionBoxes(root.collisionBoxes(), s);
        List<CollisionBox> nextInteractBoxes = rotateCollisionBoxes(root.doorInteractBoxes(), s);
        WorkbenchModels.DoorPreset nextPreset =
                root.nodeType() == WorkbenchModels.NodeType.DOOR && root.doorPreset() != null
                        ? root.doorPreset().rotateCW(s)
                        : root.doorPreset();
        WorkbenchModels.CouplerSpec nextCoupler =
                root.nodeType() == WorkbenchModels.NodeType.COUPLER && root.couplerSpec() != null
                        ? root.couplerSpec().rotateCW(s)
                        : root.couplerSpec();
        List<Node> nextChildren = transformNodeSubtreeBoxes(root.children(), boxes -> rotateCollisionBoxes(boxes, s), 1);

        return new Node(
                root.id(), root.name(), root.group(), root.visible(), root.locked(),
                nextPosX, nextPosY, nextPosZ,
                nextRot[0], nextRot[1], nextRot[2],
                root.scaleX(), root.scaleY(), root.scaleZ(),
                root.pivotX(), root.pivotY(), root.pivotZ(),
                root.meshHash(), root.textureHash(), root.sourceFormat(),
                nextChildren, root.nodeType(), root.doorDurationTicks(),
                nextKfs, nextBoxes, nextInteractBoxes, root.anchorTag(), nextPreset, root.renderLayer(),
                nextCoupler, root.lampSpec(), root.glassOpacity());
    }

    /**
     * Translates a top-level root node and all its anchor-space boxes by {@code (dx, dy, dz)}
     * and strips its transient {@link WorkbenchModels.AnchorTag}. Used when splitting an anchor-tagged
     * root group into a new {@code model_workbench} block at {@code origPos + (-dx, -dy, -dz)}.
     */
    public static Node translateNodeRoot(Node root, float dx, float dy, float dz) {
        Objects.requireNonNull(root, "root");
        List<CollisionBox> nextBoxes = translateCollisionBoxes(root.collisionBoxes(), dx, dy, dz);
        List<CollisionBox> nextInteract = translateCollisionBoxes(root.doorInteractBoxes(), dx, dy, dz);
        WorkbenchModels.CouplerSpec nextCoupler =
                root.nodeType() == WorkbenchModels.NodeType.COUPLER && root.couplerSpec() != null
                        ? root.couplerSpec().translated(dx, dy, dz)
                        : root.couplerSpec();
        List<Node> nextChildren = transformNodeSubtreeBoxes(
                root.children(), boxes -> translateCollisionBoxes(boxes, dx, dy, dz), 1);
        return new Node(
                root.id(), root.name(), root.group(), root.visible(), root.locked(),
                cleanZero(root.posX() + dx), cleanZero(root.posY() + dy), cleanZero(root.posZ() + dz),
                root.rotX(), root.rotY(), root.rotZ(),
                root.scaleX(), root.scaleY(), root.scaleZ(),
                root.pivotX(), root.pivotY(), root.pivotZ(),
                root.meshHash(), root.textureHash(), root.sourceFormat(),
                nextChildren, root.nodeType(), root.doorDurationTicks(),
                root.doorKeyframes(), nextBoxes, nextInteract, WorkbenchModels.AnchorTag.NONE, root.doorPreset(),
                root.renderLayer(), nextCoupler, root.lampSpec(), root.glassOpacity());
    }

    private static List<CollisionBox> translateCollisionBoxes(List<CollisionBox> boxes, float dx, float dy, float dz) {
        if (boxes == null || boxes.isEmpty()) return List.of();
        List<CollisionBox> out = new ArrayList<>(boxes.size());
        for (CollisionBox cb : boxes) out.add(cb.translated(dx, dy, dz));
        return out;
    }

    /**
     * Vertically flips an entire {@link SceneConfig} around block mid-plane {@code y = 0.5}
     * ({@code y' = 1 - y}), used when placing a copied workbench block with opposite {@code HALF} (TOP vs BOTTOM).
     */
    public static SceneConfig flipVertical(SceneConfig scene) {
        if (scene == null || scene.roots().isEmpty()) return scene == null ? SceneConfig.EMPTY : scene;
        List<Node> nextRoots = new ArrayList<>(scene.roots().size());
        for (Node r : scene.roots()) nextRoots.add(flipVerticalNodeRoot(r));
        return new SceneConfig(nextRoots, scene.version());
    }

    public static Node flipVerticalNodeRoot(Node root) {
        Objects.requireNonNull(root, "root");
        // F_Y = T(0, 1, 0) * diag(1, -1, 1):
        // F_Y * T(pos+piv) * Rz(rz) Ry(ry) Rx(rx) * S(sx,sy,sz) * T(-piv)
        //   = T(px+vx, 1 - py - vy, pz+vz) * Rz(-rz) Ry(+ry) Rx(-rx) * S(sx, -sy, sz) * T(-piv)
        float nextPosY = cleanZero(1.0f - root.posY() - 2.0f * root.pivotY());
        float nextRx = cleanZero(-root.rotX());
        float nextRy = cleanZero(root.rotY());
        float nextRz = cleanZero(-root.rotZ());
        float nextSy = cleanZero(-root.scaleY());

        List<Keyframe> nextKfs = root.doorKeyframes().isEmpty() ? List.of() : new ArrayList<>(root.doorKeyframes().size());
        for (Keyframe kf : root.doorKeyframes()) {
            nextKfs.add(new Keyframe(kf.time(),
                    cleanZero(kf.posX()), cleanZero(-kf.posY()), cleanZero(kf.posZ()),
                    cleanZero(-kf.rotX()), cleanZero(kf.rotY()), cleanZero(-kf.rotZ())));
        }
        List<CollisionBox> nextBoxes = flipVerticalCollisionBoxes(root.collisionBoxes());
        List<CollisionBox> nextInteract = flipVerticalCollisionBoxes(root.doorInteractBoxes());
        WorkbenchModels.DoorPreset nextPreset =
                root.nodeType() == WorkbenchModels.NodeType.DOOR && root.doorPreset() != null
                        ? root.doorPreset().flipVertical()
                        : root.doorPreset();
        WorkbenchModels.CouplerSpec nextCoupler =
                root.nodeType() == WorkbenchModels.NodeType.COUPLER && root.couplerSpec() != null
                        ? root.couplerSpec().flipVertical()
                        : root.couplerSpec();
        List<Node> nextChildren = transformNodeSubtreeBoxes(root.children(), WorkbenchTransform::flipVerticalCollisionBoxes, 1);

        return new Node(
                root.id(), root.name(), root.group(), root.visible(), root.locked(),
                root.posX(), nextPosY, root.posZ(),
                nextRx, nextRy, nextRz,
                root.scaleX(), nextSy, root.scaleZ(),
                root.pivotX(), root.pivotY(), root.pivotZ(),
                root.meshHash(), root.textureHash(), root.sourceFormat(),
                nextChildren, root.nodeType(), root.doorDurationTicks(),
                nextKfs, nextBoxes, nextInteract, WorkbenchModels.AnchorTag.NONE, nextPreset, root.renderLayer(),
                nextCoupler, root.lampSpec(), root.glassOpacity());
    }

    private static List<CollisionBox> flipVerticalCollisionBoxes(List<CollisionBox> boxes) {
        if (boxes == null || boxes.isEmpty()) return List.of();
        List<CollisionBox> out = new ArrayList<>(boxes.size());
        for (CollisionBox cb : boxes) {
            out.add(new CollisionBox(cb.id(), cb.name(),
                    cb.minX(), cleanZero(1.0f - cb.maxY()), cb.minZ(),
                    cb.maxX(), cleanZero(1.0f - cb.minY()), cb.maxZ(), cb.enabled()));
        }
        return out;
    }

    /**
     * Exact in-place horizontal mirror of a top-level {@link Node}:
     * factors {@code F * M_local = T(F*(pos+pivot)) * (F*R*F) * (F*S) * T(-pivot)} cleanly in closed form
     * (preserving {@code pivot}, {@code nodeType}, {@code doorDurationTicks}, and child transforms, with exact
     * involution {@code mirror(mirror(n)) == n} and zero gimbal lock).
     */
    public static Node mirrorNodeRoot(Node root, MirrorAxis mirror) {
        Objects.requireNonNull(root, "root");
        if (mirror == null || mirror == MirrorAxis.NONE) return root;

        float ox = root.posX() + root.pivotX();
        float oy = root.posY() + root.pivotY();
        float oz = root.posZ() + root.pivotZ();
        float[] mOrig = mirrorVec3(ox, oy, oz, mirror);
        float nextPosX = cleanZero(mOrig[0] - root.pivotX());
        float nextPosY = cleanZero(mOrig[1] - root.pivotY());
        float nextPosZ = cleanZero(mOrig[2] - root.pivotZ());

        float nextRx, nextRy, nextRz, nextSx, nextSy, nextSz;
        if (mirror == MirrorAxis.FRONT_BACK) {
            // F_X = diag(-1, 1, 1): F_X * Rz(rz) Ry(ry) Rx(rx) * F_X = Rz(-rz) Ry(-ry) Rx(+rx)
            nextRx = cleanZero(root.rotX());
            nextRy = cleanZero(-root.rotY());
            nextRz = cleanZero(-root.rotZ());
            nextSx = cleanZero(-root.scaleX());
            nextSy = cleanZero(root.scaleY());
            nextSz = cleanZero(root.scaleZ());
        } else {
            // F_Z = diag(1, 1, -1): F_Z * Rz(rz) Ry(ry) Rx(rx) * F_Z = Rz(+rz) Ry(-ry) Rx(-rx)
            nextRx = cleanZero(-root.rotX());
            nextRy = cleanZero(-root.rotY());
            nextRz = cleanZero(root.rotZ());
            nextSx = cleanZero(root.scaleX());
            nextSy = cleanZero(root.scaleY());
            nextSz = cleanZero(-root.scaleZ());
        }

        List<Keyframe> nextKfs = mirrorKeyframes(root.doorKeyframes(), mirror);
        List<CollisionBox> nextBoxes = mirrorCollisionBoxes(root.collisionBoxes(), mirror);
        List<CollisionBox> nextInteractBoxes = mirrorCollisionBoxes(root.doorInteractBoxes(), mirror);
        WorkbenchModels.DoorPreset nextPreset =
                root.nodeType() == WorkbenchModels.NodeType.DOOR && root.doorPreset() != null
                        ? (mirror == MirrorAxis.FRONT_BACK ? root.doorPreset().mirrorX() : root.doorPreset().mirrorZ())
                        : root.doorPreset();
        WorkbenchModels.CouplerSpec nextCoupler =
                root.nodeType() == WorkbenchModels.NodeType.COUPLER && root.couplerSpec() != null
                        ? (mirror == MirrorAxis.FRONT_BACK ? root.couplerSpec().mirrorX() : root.couplerSpec().mirrorZ())
                        : root.couplerSpec();
        List<Node> nextChildren = transformNodeSubtreeBoxes(root.children(), boxes -> mirrorCollisionBoxes(boxes, mirror), 1);

        return new Node(
                root.id(), root.name(), root.group(), root.visible(), root.locked(),
                nextPosX, nextPosY, nextPosZ,
                nextRx, nextRy, nextRz,
                nextSx, nextSy, nextSz,
                root.pivotX(), root.pivotY(), root.pivotZ(),
                root.meshHash(), root.textureHash(), root.sourceFormat(),
                nextChildren, root.nodeType(), root.doorDurationTicks(),
                nextKfs, nextBoxes, nextInteractBoxes, root.anchorTag(), nextPreset, root.renderLayer(),
                nextCoupler, root.lampSpec(), root.glassOpacity());
    }

    public static Keyframe rotateKeyframe(Keyframe kf, int cwQuarterTurns) {
        Objects.requireNonNull(kf, "kf");
        int s = CellPayload.normalizeQuarterTurns(cwQuarterTurns);
        if (s == 0) return kf;
        float[] rp = rotateVec3CW(kf.posX(), kf.posY(), kf.posZ(), s);
        float[] rr = conjugateZyxEulerCW(kf.rotX(), kf.rotY(), kf.rotZ(), s);
        return new Keyframe(kf.time(), cleanZero(rp[0]), cleanZero(rp[1]), cleanZero(rp[2]), rr[0], rr[1], rr[2]);
    }

    public static Keyframe mirrorKeyframe(Keyframe kf, MirrorAxis mirror) {
        Objects.requireNonNull(kf, "kf");
        if (mirror == null || mirror == MirrorAxis.NONE) return kf;
        if (mirror == MirrorAxis.FRONT_BACK) {
            return new Keyframe(kf.time(),
                    cleanZero(-kf.posX()), cleanZero(kf.posY()), cleanZero(kf.posZ()),
                    cleanZero(kf.rotX()), cleanZero(-kf.rotY()), cleanZero(-kf.rotZ()));
        }
        return new Keyframe(kf.time(),
                cleanZero(kf.posX()), cleanZero(kf.posY()), cleanZero(-kf.posZ()),
                cleanZero(-kf.rotX()), cleanZero(-kf.rotY()), cleanZero(kf.rotZ()));
    }

    /**
     * Rotates an anchor-space {@link CollisionBox} CW around block center {@code (0.5, y, 0.5)}:
     * {@code x' = 1 - z, z' = x} per 90-degree step, preserving {@code min <= max}.
     */
    public static CollisionBox rotateCollisionBox(CollisionBox box, int cwQuarterTurns) {
        Objects.requireNonNull(box, "box");
        int s = CellPayload.normalizeQuarterTurns(cwQuarterTurns);
        if (s == 0) return box;
        float nx0, nz0, nx1, nz1;
        switch (s) {
            case 1 -> {
                nx0 = cleanZero(1.0f - box.maxZ());
                nx1 = cleanZero(1.0f - box.minZ());
                nz0 = cleanZero(box.minX());
                nz1 = cleanZero(box.maxX());
            }
            case 2 -> {
                nx0 = cleanZero(1.0f - box.maxX());
                nx1 = cleanZero(1.0f - box.minX());
                nz0 = cleanZero(1.0f - box.maxZ());
                nz1 = cleanZero(1.0f - box.minZ());
            }
            case 3 -> {
                nx0 = cleanZero(box.minZ());
                nx1 = cleanZero(box.maxZ());
                nz0 = cleanZero(1.0f - box.maxX());
                nz1 = cleanZero(1.0f - box.minX());
            }
            default -> {
                return box;
            }
        }
        return new CollisionBox(box.id(), box.name(), nx0, box.minY(), nz0, nx1, box.maxY(), nz1, box.enabled());
    }

    /** Mirrors an anchor-space {@link CollisionBox} around block center {@code (0.5, y, 0.5)}. */
    public static CollisionBox mirrorCollisionBox(CollisionBox box, MirrorAxis mirror) {
        Objects.requireNonNull(box, "box");
        if (mirror == null || mirror == MirrorAxis.NONE) return box;
        if (mirror == MirrorAxis.FRONT_BACK) {
            return new CollisionBox(box.id(), box.name(),
                    cleanZero(1.0f - box.maxX()), box.minY(), box.minZ(),
                    cleanZero(1.0f - box.minX()), box.maxY(), box.maxZ(), box.enabled());
        }
        return new CollisionBox(box.id(), box.name(),
                box.minX(), box.minY(), cleanZero(1.0f - box.maxZ()),
                box.maxX(), box.maxY(), cleanZero(1.0f - box.minZ()), box.enabled());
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

    // ==================== Internal Helpers ====================

    private static List<Keyframe> rotateKeyframes(List<Keyframe> kfs, int s) {
        if (kfs.isEmpty()) return List.of();
        List<Keyframe> out = new ArrayList<>(kfs.size());
        for (Keyframe kf : kfs) out.add(rotateKeyframe(kf, s));
        return out;
    }

    private static List<Keyframe> mirrorKeyframes(List<Keyframe> kfs, MirrorAxis mirror) {
        if (kfs.isEmpty()) return List.of();
        List<Keyframe> out = new ArrayList<>(kfs.size());
        for (Keyframe kf : kfs) out.add(mirrorKeyframe(kf, mirror));
        return out;
    }

    private static List<CollisionBox> rotateCollisionBoxes(List<CollisionBox> boxes, int s) {
        if (boxes.isEmpty()) return List.of();
        List<CollisionBox> out = new ArrayList<>(boxes.size());
        for (CollisionBox cb : boxes) out.add(rotateCollisionBox(cb, s));
        return out;
    }

    private static List<CollisionBox> mirrorCollisionBoxes(List<CollisionBox> boxes, MirrorAxis mirror) {
        if (boxes.isEmpty()) return List.of();
        List<CollisionBox> out = new ArrayList<>(boxes.size());
        for (CollisionBox cb : boxes) out.add(mirrorCollisionBox(cb, mirror));
        return out;
    }

    private static ModelWorkbenchCellData.WorkbenchNode rotateCellNodeRoot(
            ModelWorkbenchCellData.WorkbenchNode root, int s) {
        float[] rOrig = rotateVec3CW(root.posX() + root.pivotX(), root.posY() + root.pivotY(), root.posZ() + root.pivotZ(), s);
        float nextPosX = cleanZero(rOrig[0] - root.pivotX());
        float nextPosY = cleanZero(rOrig[1] - root.pivotY());
        float nextPosZ = cleanZero(rOrig[2] - root.pivotZ());
        float[] nextRot = leftRotateZyxEulerCW(root.rotX(), root.rotY(), root.rotZ(), s);

        List<ModelWorkbenchCellData.DoorKeyframe> nextKfs;
        if (root.doorKeyframes().isEmpty()) {
            nextKfs = List.of();
        } else {
            nextKfs = new ArrayList<>(root.doorKeyframes().size());
            for (ModelWorkbenchCellData.DoorKeyframe kf : root.doorKeyframes()) {
                float[] rp = rotateVec3CW(kf.posX(), kf.posY(), kf.posZ(), s);
                float[] rr = conjugateZyxEulerCW(kf.rotX(), kf.rotY(), kf.rotZ(), s);
                nextKfs.add(new ModelWorkbenchCellData.DoorKeyframe(
                        kf.time(), cleanZero(rp[0]), cleanZero(rp[1]), cleanZero(rp[2]), rr[0], rr[1], rr[2]));
            }
        }

        List<ModelWorkbenchCellData.CollisionBox> nextBoxes;
        if (root.collisionBoxes().isEmpty()) {
            nextBoxes = List.of();
        } else {
            nextBoxes = new ArrayList<>(root.collisionBoxes().size());
            for (ModelWorkbenchCellData.CollisionBox cb : root.collisionBoxes()) {
                nextBoxes.add(cb.rotateCW(s));
            }
        }
        List<ModelWorkbenchCellData.CollisionBox> nextInteract;
        if (root.doorInteractBoxes().isEmpty()) {
            nextInteract = List.of();
        } else {
            nextInteract = new ArrayList<>(root.doorInteractBoxes().size());
            for (ModelWorkbenchCellData.CollisionBox cb : root.doorInteractBoxes()) {
                nextInteract.add(cb.rotateCW(s));
            }
        }

        ModelWorkbenchCellData.DoorPreset nextPreset = root.doorPreset() != null
                ? root.doorPreset().rotateCW(s)
                : null;
        ModelWorkbenchCellData.CouplerSpec nextCoupler = root.couplerSpec() != null
                ? root.couplerSpec().rotateCW(s)
                : null;
        List<ModelWorkbenchCellData.WorkbenchNode> nextChildren =
                transformCellSubtreeBoxes(root.children(), boxes -> rotateCellCollisionBoxes(boxes, s), 1);

        return new ModelWorkbenchCellData.WorkbenchNode(
                root.id(), root.name(), root.group(), root.visible(), root.locked(),
                nextPosX, nextPosY, nextPosZ,
                nextRot[0], nextRot[1], nextRot[2],
                root.scaleX(), root.scaleY(), root.scaleZ(),
                root.pivotX(), root.pivotY(), root.pivotZ(),
                root.meshHash(), root.textureHash(), root.sourceFormat(),
                nextChildren, root.nodeType(), root.doorDurationTicks(),
                nextKfs, nextBoxes, nextInteract, nextPreset, root.renderLayer(),
                nextCoupler, root.lampSpec(), root.glassOpacity());
    }

    private static ModelWorkbenchCellData.WorkbenchNode mirrorCellNodeRoot(
            ModelWorkbenchCellData.WorkbenchNode root, MirrorAxis mirror) {
        float[] mOrig = mirrorVec3(root.posX() + root.pivotX(), root.posY() + root.pivotY(), root.posZ() + root.pivotZ(), mirror);
        float nextPosX = cleanZero(mOrig[0] - root.pivotX());
        float nextPosY = cleanZero(mOrig[1] - root.pivotY());
        float nextPosZ = cleanZero(mOrig[2] - root.pivotZ());

        float nextRx, nextRy, nextRz, nextSx, nextSy, nextSz;
        if (mirror == MirrorAxis.FRONT_BACK) {
            nextRx = cleanZero(root.rotX());
            nextRy = cleanZero(-root.rotY());
            nextRz = cleanZero(-root.rotZ());
            nextSx = cleanZero(-root.scaleX());
            nextSy = cleanZero(root.scaleY());
            nextSz = cleanZero(root.scaleZ());
        } else {
            nextRx = cleanZero(-root.rotX());
            nextRy = cleanZero(-root.rotY());
            nextRz = cleanZero(root.rotZ());
            nextSx = cleanZero(root.scaleX());
            nextSy = cleanZero(root.scaleY());
            nextSz = cleanZero(-root.scaleZ());
        }

        List<ModelWorkbenchCellData.DoorKeyframe> nextKfs;
        if (root.doorKeyframes().isEmpty()) {
            nextKfs = List.of();
        } else {
            nextKfs = new ArrayList<>(root.doorKeyframes().size());
            for (ModelWorkbenchCellData.DoorKeyframe kf : root.doorKeyframes()) {
                if (mirror == MirrorAxis.FRONT_BACK) {
                    nextKfs.add(new ModelWorkbenchCellData.DoorKeyframe(
                            kf.time(), cleanZero(-kf.posX()), cleanZero(kf.posY()), cleanZero(kf.posZ()),
                            cleanZero(kf.rotX()), cleanZero(-kf.rotY()), cleanZero(-kf.rotZ())));
                } else {
                    nextKfs.add(new ModelWorkbenchCellData.DoorKeyframe(
                            kf.time(), cleanZero(kf.posX()), cleanZero(kf.posY()), cleanZero(-kf.posZ()),
                            cleanZero(-kf.rotX()), cleanZero(-kf.rotY()), cleanZero(kf.rotZ())));
                }
            }
        }

        List<ModelWorkbenchCellData.CollisionBox> nextBoxes = mirrorCellCollisionBoxes(root.collisionBoxes(), mirror);
        List<ModelWorkbenchCellData.CollisionBox> nextInteract = mirrorCellCollisionBoxes(root.doorInteractBoxes(), mirror);
        ModelWorkbenchCellData.DoorPreset nextPreset = root.doorPreset() != null
                ? (mirror == MirrorAxis.FRONT_BACK ? root.doorPreset().mirrorX() : root.doorPreset().mirrorZ())
                : null;
        ModelWorkbenchCellData.CouplerSpec nextCoupler = root.couplerSpec() != null
                ? (mirror == MirrorAxis.FRONT_BACK ? root.couplerSpec().mirrorX() : root.couplerSpec().mirrorZ())
                : null;
        List<ModelWorkbenchCellData.WorkbenchNode> nextChildren =
                transformCellSubtreeBoxes(root.children(), boxes -> mirrorCellCollisionBoxes(boxes, mirror), 1);

        return new ModelWorkbenchCellData.WorkbenchNode(
                root.id(), root.name(), root.group(), root.visible(), root.locked(),
                nextPosX, nextPosY, nextPosZ,
                nextRx, nextRy, nextRz,
                nextSx, nextSy, nextSz,
                root.pivotX(), root.pivotY(), root.pivotZ(),
                root.meshHash(), root.textureHash(), root.sourceFormat(),
                nextChildren, root.nodeType(), root.doorDurationTicks(),
                nextKfs, nextBoxes, nextInteract, nextPreset, root.renderLayer(),
                nextCoupler, root.lampSpec(), root.glassOpacity());
    }

    private static List<Node> transformNodeSubtreeBoxes(
            List<Node> nodes, UnaryOperator<List<CollisionBox>> boxTransform, int depth) {
        if (nodes == null || nodes.isEmpty() || depth > Node.MAX_DEPTH) return nodes;
        boolean anyChanged = false;
        List<Node> out = new ArrayList<>(nodes.size());
        for (Node n : nodes) {
            List<CollisionBox> nextBoxes = n.collisionBoxes().isEmpty()
                    ? n.collisionBoxes()
                    : boxTransform.apply(n.collisionBoxes());
            List<CollisionBox> nextInteract = n.doorInteractBoxes().isEmpty()
                    ? n.doorInteractBoxes()
                    : boxTransform.apply(n.doorInteractBoxes());
            List<Node> nextChildren = transformNodeSubtreeBoxes(n.children(), boxTransform, depth + 1);
            if (nextBoxes != n.collisionBoxes() || nextInteract != n.doorInteractBoxes() || nextChildren != n.children()) {
                anyChanged = true;
                out.add(new Node(
                        n.id(), n.name(), n.group(), n.visible(), n.locked(),
                        n.posX(), n.posY(), n.posZ(),
                        n.rotX(), n.rotY(), n.rotZ(),
                        n.scaleX(), n.scaleY(), n.scaleZ(),
                        n.pivotX(), n.pivotY(), n.pivotZ(),
                        n.meshHash(), n.textureHash(), n.sourceFormat(),
                        nextChildren, n.nodeType(), n.doorDurationTicks(),
                        n.doorKeyframes(), nextBoxes, nextInteract, n.anchorTag(), n.doorPreset(),
                        n.renderLayer(), n.couplerSpec(), n.lampSpec(), n.glassOpacity()));
            } else {
                out.add(n);
            }
        }
        return anyChanged ? out : nodes;
    }

    private static List<ModelWorkbenchCellData.WorkbenchNode> transformCellSubtreeBoxes(
            List<ModelWorkbenchCellData.WorkbenchNode> nodes,
            UnaryOperator<List<ModelWorkbenchCellData.CollisionBox>> boxTransform,
            int depth) {
        if (nodes == null || nodes.isEmpty() || depth > ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH) return nodes;
        boolean anyChanged = false;
        List<ModelWorkbenchCellData.WorkbenchNode> out = new ArrayList<>(nodes.size());
        for (ModelWorkbenchCellData.WorkbenchNode n : nodes) {
            List<ModelWorkbenchCellData.CollisionBox> nextBoxes = n.collisionBoxes().isEmpty()
                    ? n.collisionBoxes()
                    : boxTransform.apply(n.collisionBoxes());
            List<ModelWorkbenchCellData.CollisionBox> nextInteract = n.doorInteractBoxes().isEmpty()
                    ? n.doorInteractBoxes()
                    : boxTransform.apply(n.doorInteractBoxes());
            List<ModelWorkbenchCellData.WorkbenchNode> nextChildren =
                    transformCellSubtreeBoxes(n.children(), boxTransform, depth + 1);
            if (nextBoxes != n.collisionBoxes() || nextInteract != n.doorInteractBoxes() || nextChildren != n.children()) {
                anyChanged = true;
                out.add(new ModelWorkbenchCellData.WorkbenchNode(
                        n.id(), n.name(), n.group(), n.visible(), n.locked(),
                        n.posX(), n.posY(), n.posZ(),
                        n.rotX(), n.rotY(), n.rotZ(),
                        n.scaleX(), n.scaleY(), n.scaleZ(),
                        n.pivotX(), n.pivotY(), n.pivotZ(),
                        n.meshHash(), n.textureHash(), n.sourceFormat(),
                        nextChildren, n.nodeType(), n.doorDurationTicks(),
                        n.doorKeyframes(), nextBoxes, nextInteract, n.doorPreset(),
                        n.renderLayer(), n.couplerSpec(), n.lampSpec(), n.glassOpacity()));
            } else {
                out.add(n);
            }
        }
        return anyChanged ? out : nodes;
    }

    private static List<ModelWorkbenchCellData.CollisionBox> rotateCellCollisionBoxes(
            List<ModelWorkbenchCellData.CollisionBox> boxes, int s) {
        if (boxes.isEmpty()) return List.of();
        List<ModelWorkbenchCellData.CollisionBox> out = new ArrayList<>(boxes.size());
        for (ModelWorkbenchCellData.CollisionBox cb : boxes) out.add(cb.rotateCW(s));
        return out;
    }

    private static List<ModelWorkbenchCellData.CollisionBox> mirrorCellCollisionBoxes(
            List<ModelWorkbenchCellData.CollisionBox> boxes, MirrorAxis mirror) {
        if (boxes.isEmpty()) return List.of();
        List<ModelWorkbenchCellData.CollisionBox> out = new ArrayList<>(boxes.size());
        for (ModelWorkbenchCellData.CollisionBox cb : boxes) {
            if (mirror == MirrorAxis.FRONT_BACK) {
                out.add(new ModelWorkbenchCellData.CollisionBox(
                        cb.id(), cb.name(),
                        cleanZero(1.0f - cb.maxX()), cb.minY(), cb.minZ(),
                        cleanZero(1.0f - cb.minX()), cb.maxY(), cb.maxZ(), cb.enabled()));
            } else {
                out.add(new ModelWorkbenchCellData.CollisionBox(
                        cb.id(), cb.name(),
                        cb.minX(), cb.minY(), cleanZero(1.0f - cb.maxZ()),
                        cb.maxX(), cb.maxY(), cleanZero(1.0f - cb.minZ()), cb.enabled()));
            }
        }
        return out;
    }

    private static List<Cell> rotateRelativeOffsets(List<Cell> offsets, int s) {
        if (offsets.isEmpty()) return List.of();
        List<Cell> out = new ArrayList<>(offsets.size());
        for (Cell off : offsets) out.add(rotateRelativeAnchor(off, s));
        return out;
    }

    private static List<Cell> mirrorRelativeOffsets(List<Cell> offsets, MirrorAxis mirror) {
        if (offsets.isEmpty()) return List.of();
        List<Cell> out = new ArrayList<>(offsets.size());
        for (Cell off : offsets) out.add(mirrorRelativeAnchor(off, mirror));
        return out;
    }

    private static List<AABB> mirrorLocalAabbs(List<AABB> boxes, MirrorAxis mirror) {
        if (boxes.isEmpty()) return List.of();
        List<AABB> out = new ArrayList<>(boxes.size());
        for (AABB b : boxes) out.add(mirrorLocalAabb(b, mirror));
        return out;
    }

    private static float[] rotateVec3CW(float x, float y, float z, int s) {
        return switch (s) {
            case 1 -> new float[]{cleanZero(-z), cleanZero(y), cleanZero(x)};
            case 2 -> new float[]{cleanZero(-x), cleanZero(y), cleanZero(-z)};
            case 3 -> new float[]{cleanZero(z), cleanZero(y), cleanZero(-x)};
            default -> new float[]{cleanZero(x), cleanZero(y), cleanZero(z)};
        };
    }

    private static float[] mirrorVec3(float x, float y, float z, MirrorAxis mirror) {
        return mirror == MirrorAxis.FRONT_BACK
                ? new float[]{cleanZero(-x), cleanZero(y), cleanZero(z)}
                : new float[]{cleanZero(x), cleanZero(y), cleanZero(-z)};
    }

    private static Mat4 exactRotationYCW(int cwSteps) {
        return switch (CellPayload.normalizeQuarterTurns(cwSteps)) {
            case 1 -> Mat4.fromAffineRows(0, 0, -1, 0, 0, 1, 0, 0, 1, 0, 0, 0);
            case 2 -> Mat4.fromAffineRows(-1, 0, 0, 0, 0, 1, 0, 0, 0, 0, -1, 0);
            case 3 -> Mat4.fromAffineRows(0, 0, 1, 0, 0, 1, 0, 0, -1, 0, 0, 0);
            default -> Mat4.IDENTITY;
        };
    }

    /**
     * Left-multiplies {@code Rz(rz) * Ry(ry) * Rx(rx)} by horizontal CW Y-rotation {@code Ry(-cwSteps * 90 deg)}
     * and returns exact equivalent ZYX Euler degrees {@code [rx', ry', rz']}.
     */
    private static float[] leftRotateZyxEulerCW(float rxDeg, float ryDeg, float rzDeg, int s) {
        if (s == 0) return new float[]{cleanZero(rxDeg), cleanZero(ryDeg), cleanZero(rzDeg)};
        if (Math.abs(rzDeg) < 1e-6f) {
            return new float[]{cleanZero(rxDeg), wrapSigned180(ryDeg - s * 90f), 0f};
        }
        Mat4 local = Mat4.rotationZ(Math.toRadians(rzDeg))
                .mul(Mat4.rotationY(Math.toRadians(ryDeg)))
                .mul(Mat4.rotationX(Math.toRadians(rxDeg)));
        return extractZyxEulerDegrees(exactRotationYCW(s).mul(local));
    }

    /**
     * Conjugates a ZYX Euler rotation by horizontal CW Y-rotation:
     * {@code Ry(-s*90) * Rz(rz) * Ry(ry) * Rx(rx) * Ry(+s*90)}.
     * Pure single-axis rotations around X, Y, or Z are transformed analytically without mod-360 wrapping so
     * multi-turn door animations (up to ±720 deg) preserve exact interpolation direction and magnitude.
     */
    private static float[] conjugateZyxEulerCW(float rxDeg, float ryDeg, float rzDeg, int s) {
        if (s == 0) return new float[]{cleanZero(rxDeg), cleanZero(ryDeg), cleanZero(rzDeg)};
        boolean zeroX = Math.abs(rxDeg) < 1e-6f;
        boolean zeroY = Math.abs(ryDeg) < 1e-6f;
        boolean zeroZ = Math.abs(rzDeg) < 1e-6f;
        if (zeroX && zeroZ) {
            return new float[]{0f, cleanZero(ryDeg), 0f};
        }
        if (zeroY && zeroZ) {
            return switch (s) {
                case 1 -> new float[]{0f, 0f, cleanZero(rxDeg)};
                case 2 -> new float[]{cleanZero(-rxDeg), 0f, 0f};
                case 3 -> new float[]{0f, 0f, cleanZero(-rxDeg)};
                default -> new float[]{cleanZero(rxDeg), 0f, 0f};
            };
        }
        if (zeroX && zeroY) {
            return switch (s) {
                case 1 -> new float[]{cleanZero(-rzDeg), 0f, 0f};
                case 2 -> new float[]{0f, 0f, cleanZero(-rzDeg)};
                case 3 -> new float[]{cleanZero(rzDeg), 0f, 0f};
                default -> new float[]{0f, 0f, cleanZero(rzDeg)};
            };
        }
        Mat4 local = Mat4.rotationZ(Math.toRadians(rzDeg))
                .mul(Mat4.rotationY(Math.toRadians(ryDeg)))
                .mul(Mat4.rotationX(Math.toRadians(rxDeg)));
        Mat4 conj = exactRotationYCW(s).mul(local).mul(exactRotationYCW(4 - s));
        return extractZyxEulerDegrees(conj);
    }

    /** Extracts exact ZYX Euler angles (degrees) from an orthonormal rotation matrix {@code Rz * Ry * Rx}. */
    private static float[] extractZyxEulerDegrees(Mat4 m) {
        double m20 = m.get(2, 0);
        double sinY = MathClamp.clamp(-m20, -1.0, 1.0);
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
        return new float[]{
                snapZeroDeg((float) Math.toDegrees(rxRad)),
                snapZeroDeg((float) Math.toDegrees(ryRad)),
                snapZeroDeg((float) Math.toDegrees(rzRad))
        };
    }

    private static float wrapSigned180(float deg) {
        if (!Float.isFinite(deg)) return 0f;
        float r = ((deg + 180f) % 360f + 360f) % 360f - 180f;
        return Math.abs(r) < 1e-5f ? 0f : r;
    }

    private static float snapZeroDeg(float deg) {
        return Math.abs(deg) < 1e-4f ? 0f : deg;
    }

    private static float cleanZero(float v) {
        return v == 0.0f ? 0.0f : v;
    }

    private static double cleanZero(double v) {
        return v == 0.0 ? 0.0 : v;
    }
}
