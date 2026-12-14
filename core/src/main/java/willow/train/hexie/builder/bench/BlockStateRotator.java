package willow.train.hexie.builder.bench;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockSpace.TouchingAttachment;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.consist.model.CouplingFacing;

/**
 * Pure-Java horizontal CW 90-degree rotation engine for Z6 builder operations
 * (Assembly Bench pack/expand, carriage region rotation, and archive normalization).
 *
 * <p>Delegates blockstate property rotation cleanly to {@link BlockStateData#rotateCW(int)}
 * ({@code facing}, {@code orientation}, {@code axis}, {@code hinge}, 16-step {@code rotation},
 * rail {@code shape}, {@code owner_x}/{@code owner_z} with {@link #OWNER_OFFSET_BIAS}{@code = 3},
 * and 4-way cardinals) and adds builder-specific carriage-level transforms:
 * <ul>
 *   <li>Cross-facing bogey longitudinal and {@code reversed} sign flip for both standalone
 *       {@link BogeyCellData} and CRH2A integrated {@link HeadCellData.Crh2Head} bogeys so
 *       world-space bogey offset and asymmetric orientation remain invariant across all 4 bench
 *       facings;</li>
 *   <li>Attachment orientation + anchor cell rotation via {@link AttachmentData#rotateCW(int, Cell)};</li>
 *   <li>Cell, vector, point, face, and {@link CouplingFacing} coordinate transforms around the
 *       carriage origin;</li>
 *   <li>Zero Minecraft/NeoForge/JOML/regex/raw-string dependencies.</li>
 * </ul>
 *
 * <p>Note: {@code equipment_rotation} ({@code Carriage25GFloorBlock}) is encoded relative to
 * {@code facing} ({@code y = facing_y + equipment_rotation * 90}, matching
 * {@code Carriage25GFloorBlock.rotate} and {@code Carriage25FloorCheck}), so it is intentionally
 * preserved unchanged by {@link BlockStateData#rotateCW(int)} and
 * {@link #rotateStateAndPayload(BlockStateData, int, Face, Face)}.
 */
public final class BlockStateRotator {

    /**
     * Exact {@code PartMemberBlock.OFFSET_BIAS = 3}: integer properties {@code owner_x},
     * {@code owner_y}, {@code owner_z} in {@code [0, 6]} encode signed offsets in {@code [-3, +3]}.
     */
    public static final int OWNER_OFFSET_BIAS = BlockStateData.OWNER_OFFSET_BIAS;
    public static final int MAX_OWNER_PROPERTY_VALUE = BlockStateData.MAX_OWNER_PROPERTY_VALUE;
    public static final int MIN_OWNER_OFFSET = -OWNER_OFFSET_BIAS;
    public static final int MAX_OWNER_OFFSET = OWNER_OFFSET_BIAS;

    private BlockStateRotator() {}

    /** Platform hook for modded blocks whose geometry and opaque block entity data rotate together. */
    @FunctionalInterface
    public interface ExternalBlockRotation {
        BlockStateData rotate(BlockStateData source, BlockStateData rotated, int clockwiseSteps);
    }

    private static volatile ExternalBlockRotation externalBlockRotation;

    public static void setExternalBlockRotation(ExternalBlockRotation rotation) {
        externalBlockRotation = rotation;
    }

    // =========================================================================
    // 1. Quarter-Turn & Facing Utilities
    // =========================================================================

    /** Normalizes any signed quarter-turn count into {@code [0, 3]}. */
    public static int normalizeSteps(int cwSteps) {
        return CellPayload.normalizeQuarterTurns(cwSteps);
    }

    /** Inverse CW quarter-turn count ({@code (4 - normalizeSteps(cwSteps)) & 3}). */
    public static int inverseSteps(int cwSteps) {
        return CellPayload.normalizeQuarterTurns(-cwSteps);
    }

    /** Normalizes any {@link Face} (including {@code null}, {@code UP}, {@code DOWN}) to horizontal, defaulting to {@link Face#NORTH}. */
    public static Face normalizeHorizontal(Face facing) {
        return HeadLayoutMath.normalizeHorizontal(facing);
    }

    /** Clockwise 90-degree turns from canonical {@link Face#NORTH} to {@code facing} ({@code NORTH=0, EAST=1, SOUTH=2, WEST=3}). */
    public static int cwStepsFromNorth(Face facing) {
        return BlockSpaceOps.cwStepsFromNorth(facing);
    }

    /** Clockwise 90-degree turns from {@code sourceFacing} back to canonical {@link Face#NORTH} ({@code NORTH=0, EAST=3, SOUTH=2, WEST=1}). */
    public static int cwStepsToNorth(Face sourceFacing) {
        return inverseSteps(cwStepsFromNorth(sourceFacing));
    }

    /** Clockwise 90-degree turns taking {@code sourceFacing} to {@code targetFacing} in {@code [0, 3]}. */
    public static int cwStepsBetween(Face sourceFacing, Face targetFacing) {
        return normalizeSteps(cwStepsFromNorth(targetFacing) - cwStepsFromNorth(sourceFacing));
    }

    /** Returns {@code true} iff {@code facing} lies on the horizontal X axis ({@link Face#EAST} or {@link Face#WEST}). */
    public static boolean isXAxis(Face facing) {
        Face horizontal = normalizeHorizontal(facing);
        return horizontal == Face.EAST || horizontal == Face.WEST;
    }

    /**
     * Exact Minecraft {@code Direction.AxisDirection.getStep()} sign:
     * {@code EAST}/{@code SOUTH}/{@code UP} = {@code +1}; {@code WEST}/{@code NORTH}/{@code DOWN} = {@code -1}.
     */
    public static int axisDirectionStep(Face facing) {
        if (facing == null) {
            return -1;
        }
        return switch (facing) {
            case EAST, SOUTH, UP -> 1;
            case WEST, NORTH, DOWN -> -1;
        };
    }

    /**
     * Returns {@code true} when rotating a horizontal axis-aligned bogey ({@code +X} or {@code +Z})
     * CW by {@code cwSteps} reverses the sign of its positive unsigned axis vector, matching
     * {@code HexieBogeyBlockEntity.transform}.
     */
    public static boolean doesAxisSignFlip(int cwSteps, boolean sourceAxisIsX) {
        int s = normalizeSteps(cwSteps);
        return switch (s) {
            case 1 -> !sourceAxisIsX; // +Z -> -X flips; +X -> +Z keeps sign
            case 2 -> true;           // 180 deg always flips
            case 3 -> sourceAxisIsX;  // +X -> -Z flips; +Z -> +X keeps sign
            default -> false;
        };
    }

    /**
     * Returns {@code true} when an axis aligned with {@code sourceFacing} flips its positive
     * coordinate sign upon reorienting to {@code targetFacing} (equivalent to
     * {@code axisDirectionStep(source) * axisDirectionStep(target) < 0}).
     */
    public static boolean doesAxisSignFlip(Face sourceFacing, Face targetFacing) {
        return axisDirectionStep(normalizeHorizontal(sourceFacing))
                * axisDirectionStep(normalizeHorizontal(targetFacing)) < 0;
    }

    // =========================================================================
    // 2. Cell, Vector, Point3, Face & CouplingFacing Transforms
    // =========================================================================

    /** Rotates a relative cell coordinate {@code (x, y, z)} CW around carriage origin {@code (0, 0, 0)}. */
    public static Cell rotateCell(Cell relative, int cwSteps) {
        return BlockSpaceOps.rotateCellCW(relative, cwSteps);
    }

    /** Maps a canonical local cell into world coordinates rotated CW around {@code carriageOrigin}. */
    public static Cell toWorldCell(Cell carriageOrigin, Cell localCanonical, int cwSteps) {
        return BlockSpaceOps.toWorldCell(carriageOrigin, localCanonical, cwSteps);
    }

    /** Maps a canonical {@link Face#NORTH} local cell into world coordinates for a bench facing {@code benchFacing}. */
    public static Cell toWorldCell(Cell carriageOrigin, Cell localCanonical, Face benchFacing) {
        return BlockSpaceOps.toWorldCell(carriageOrigin, localCanonical, cwStepsFromNorth(benchFacing));
    }

    /** Inverse of {@link #toWorldCell(Cell, Cell, int)}: maps a world cell into canonical local coordinates. */
    public static Cell toLocalCell(Cell carriageOrigin, Cell worldCell, int cwSteps) {
        return BlockSpaceOps.toLocalCell(carriageOrigin, worldCell, cwSteps);
    }

    /** Inverse of {@link #toWorldCell(Cell, Cell, Face)}: maps a world cell into canonical {@link Face#NORTH} local coordinates. */
    public static Cell toLocalCell(Cell carriageOrigin, Cell worldCell, Face benchFacing) {
        return BlockSpaceOps.toLocalCell(carriageOrigin, worldCell, cwStepsFromNorth(benchFacing));
    }

    /** Maps {@code sourceCell} from {@code sourceOrigin}'s frame into {@code targetOrigin}'s frame rotated CW by {@code cwSteps}. */
    public static Cell mapCell(Cell sourceCell, Cell sourceOrigin, Cell targetOrigin, int cwSteps) {
        Objects.requireNonNull(sourceCell, "sourceCell");
        Objects.requireNonNull(sourceOrigin, "sourceOrigin");
        Objects.requireNonNull(targetOrigin, "targetOrigin");
        Cell relative = new Cell(
                sourceCell.x() - sourceOrigin.x(),
                sourceCell.y() - sourceOrigin.y(),
                sourceCell.z() - sourceOrigin.z());
        return BlockSpaceOps.toWorldCell(targetOrigin, relative, cwSteps);
    }

    /** Rotates a 3D vector CW around Y origin {@code (0, 0, 0)}. */
    public static Vec rotateVec(Vec relative, int cwSteps) {
        Objects.requireNonNull(relative, "relative");
        int s = normalizeSteps(cwSteps);
        return switch (s) {
            case 1 -> new Vec(-relative.z(), relative.y(), relative.x());
            case 2 -> new Vec(-relative.x(), relative.y(), -relative.z());
            case 3 -> new Vec(relative.z(), relative.y(), -relative.x());
            default -> relative;
        };
    }

    /** Rotates a 3D {@link Point3} offset CW around Y origin {@code (0, 0, 0)}. */
    public static Point3 rotatePoint(Point3 relative, int cwSteps) {
        Objects.requireNonNull(relative, "relative");
        int s = normalizeSteps(cwSteps);
        return switch (s) {
            case 1 -> new Point3(-relative.z(), relative.y(), relative.x());
            case 2 -> new Point3(-relative.x(), relative.y(), -relative.z());
            case 3 -> new Point3(relative.z(), relative.y(), -relative.x());
            default -> relative;
        };
    }

    /** Rotates a {@link Face} CW around Y ({@link Face#UP} and {@link Face#DOWN} remain unchanged). */
    public static Face rotateFace(Face face, int cwSteps) {
        return BlockSpaceOps.rotateFaceCW(face, cwSteps);
    }

    /** Rotates a horizontal {@link CouplingFacing} CW by {@code cwSteps}. */
    public static CouplingFacing rotateCouplingFacing(CouplingFacing facing, int cwSteps) {
        Objects.requireNonNull(facing, "facing");
        int s = normalizeSteps(cwSteps);
        if (s == 0) {
            return facing;
        }
        CouplingFacing cur = facing;
        for (int i = 0; i < s; i++) {
            cur = switch (cur) {
                case NORTH -> CouplingFacing.EAST;
                case EAST -> CouplingFacing.SOUTH;
                case SOUTH -> CouplingFacing.WEST;
                case WEST -> CouplingFacing.NORTH;
            };
        }
        return cur;
    }

    /** Converts a horizontal {@link Face} to {@link CouplingFacing} (vertical/{@code null} defaults to {@link CouplingFacing#NORTH}). */
    public static CouplingFacing toCouplingFacing(Face horizontalFacing) {
        return switch (normalizeHorizontal(horizontalFacing)) {
            case EAST -> CouplingFacing.EAST;
            case SOUTH -> CouplingFacing.SOUTH;
            case WEST -> CouplingFacing.WEST;
            default -> CouplingFacing.NORTH;
        };
    }

    /**
     * Computes the CRH2A integrated head bogey mount cell ({@link HeadLayoutMath#CRH2A_BOGEY_PART} = 17)
     * relative to {@code headRootCell} for the given {@code headFacing}.
     */
    public static Cell crh2aHeadBogeyCell(Cell headRootCell, Face headFacing) {
        Objects.requireNonNull(headRootCell, "headRootCell");
        Cell off = HeadLayoutMath.offset45(HeadLayoutMath.CRH2A_BOGEY_PART, headFacing);
        return new Cell(headRootCell.x() + off.x(), headRootCell.y() + off.y(), headRootCell.z() + off.z());
    }

    // =========================================================================
    // 3. Individual Blockstate Property Helpers
    // =========================================================================

    /** Rotates a horizontal cardinal property string ({@code north/east/south/west}) CW by {@code cwSteps}. */
    public static String rotateCardinal(String cardinal, int cwSteps) {
        return BlockStateData.rotateCardinal(cardinal, cwSteps);
    }

    /**
     * Rotates a vanilla rail {@code shape} property CW by {@code cwSteps}.
     * Non-rail values (including stair shapes) are returned unchanged.
     */
    public static String rotateRailShape(String shape, int cwSteps) {
        return BlockStateData.rotateRailShape(shape, cwSteps);
    }

    /** Rotates a vanilla 16-step {@code rotation} property ({@code 0..15}) CW by {@code cwSteps}: {@code (rot + s * 4) & 15}. */
    public static int rotateVanillaRotation16(int rot0to15, int cwSteps) {
        return BlockStateData.rotateRotation16(rot0to15, cwSteps);
    }

    /**
     * Advances a 4-step {@code equipment_rotation} value ({@code 0..3}) CW by {@code cwSteps}:
     * {@code (rot + s) & 3} (e.g., for explicit in-place equipment cycling).
     *
     * <p>Note: During whole-block / carriage structure rotation ({@link BlockStateData#rotateCW(int)}
     * and {@link #rotateStateAndPayload(BlockStateData, int, Face, Face)}), {@code equipment_rotation}
     * is NOT modified because {@code Carriage25GFloorBlock}'s {@code equipment_rotation} is relative
     * to {@code facing} ({@code y = facing_y + equipment_rotation * 90}, matching
     * {@code Carriage25GFloorBlock.rotate}).
     */
    public static int rotateEquipmentRotation(int rot0to3, int cwSteps) {
        return (rot0to3 + normalizeSteps(cwSteps)) & 3;
    }

    /**
     * Rotates biased {@code PartMemberBlock} owner properties {@code (owner_x, owner_z)} in {@code [0, 6]}
     * around {@link #OWNER_OFFSET_BIAS}{@code = 3}:
     * {@code dx = ox - 3, dz = oz - 3 -> rotateCW(dx, dz, cwSteps) -> (ndx + 3, ndz + 3)}.
     *
     * @return two-element array {@code [rotatedOwnerX, rotatedOwnerZ]}, both guaranteed in {@code [0, 6]}
     * @throws IllegalArgumentException if either input lies outside {@code [0, 6]}
     */
    public static int[] rotateOwnerPropertyPair(int ownerX0to6, int ownerZ0to6, int cwSteps) {
        if (ownerX0to6 < 0 || ownerX0to6 > MAX_OWNER_PROPERTY_VALUE
                || ownerZ0to6 < 0 || ownerZ0to6 > MAX_OWNER_PROPERTY_VALUE) {
            throw new IllegalArgumentException(
                    "owner_x/owner_z must lie in [0, " + MAX_OWNER_PROPERTY_VALUE + "], got ("
                            + ownerX0to6 + ", " + ownerZ0to6 + ")");
        }
        int s = normalizeSteps(cwSteps);
        if (s == 0) {
            return new int[]{ownerX0to6, ownerZ0to6};
        }
        int dx = ownerX0to6 - OWNER_OFFSET_BIAS;
        int dz = ownerZ0to6 - OWNER_OFFSET_BIAS;
        int ndx;
        int ndz;
        switch (s) {
            case 1 -> { ndx = -dz; ndz = dx; }
            case 2 -> { ndx = -dx; ndz = -dz; }
            case 3 -> { ndx = dz; ndz = -dx; }
            default -> { ndx = dx; ndz = dz; }
        }
        return new int[]{ndx + OWNER_OFFSET_BIAS, ndz + OWNER_OFFSET_BIAS};
    }

    // =========================================================================
    // 4. BlockState + Strong-Typed CellPayload Rotation
    // =========================================================================

    /**
     * Rotates ALL blockstate properties AND strong-typed {@link CellPayload} CW by {@code cwSteps} ({@code 0..3}).
     *
     * <p>Delegates property and standard payload rotation to {@link BlockStateData#rotateCW(int)}
     * (which preserves {@code equipment_rotation} unchanged since it is relative to {@code facing},
     * matching {@code Carriage25GFloorBlock.rotate}) and applies cross-facing bogey longitudinal +
     * {@code reversed} sign transformation for both {@link BogeyCellData} and
     * {@link HeadCellData.Crh2Head} using pre-rotation {@code axis}/{@code facing} properties
     * (falling back to {@code sourceBenchFacing} when absent).
     */
    public static BlockStateData rotateStateAndPayload(
            BlockStateData state,
            int cwSteps,
            Face sourceBenchFacing,
            Face targetBenchFacing) {
        Objects.requireNonNull(state, "state");
        int s = normalizeSteps(cwSteps);
        if (s == 0) {
            return state;
        }

        // Delegate all blockstate properties and non-bogey payloads to BlockStateData.rotateCW(s).
        BlockStateData rotated = state.rotateCW(s);
        ExternalBlockRotation external = externalBlockRotation;
        if (external != null && !state.blockId().isHexie()) {
            rotated = external.rotate(state, rotated, s);
        }

        if (state.payload().isPresent()) {
            CellPayload originalPayload = state.payload().get();
            if (originalPayload instanceof BogeyCellData bogey) {
                String axisProp = state.properties().get("axis");
                boolean sourceAxisIsX;
                if ("x".equals(axisProp)) {
                    sourceAxisIsX = true;
                } else if ("z".equals(axisProp)) {
                    sourceAxisIsX = false;
                } else {
                    sourceAxisIsX = isXAxis(sourceBenchFacing);
                }
                rotated = rotated.withPayload(rotateBogeyPayload(bogey, s, sourceAxisIsX));
            } else if (originalPayload instanceof HeadCellData.Crh2Head crh2) {
                Face parsedFacing = BlockStateData.parseHorizontalFace(state.properties().get("facing"));
                Face sourceHeadFacing = parsedFacing != null ? parsedFacing : normalizeHorizontal(sourceBenchFacing);
                rotated = rotated.withPayload(rotateCrh2HeadPayload(crh2, s, sourceHeadFacing));
            }
        }
        return rotated;
    }

    /** Convenience overload deriving {@code cwSteps} from {@link #cwStepsBetween(Face, Face)}. */
    public static BlockStateData rotateStateAndPayload(
            BlockStateData state, Face sourceBenchFacing, Face targetBenchFacing) {
        return rotateStateAndPayload(
                state, cwStepsBetween(sourceBenchFacing, targetBenchFacing), sourceBenchFacing, targetBenchFacing);
    }

    /** Packs a world block state on a bench facing {@code sourceBenchFacing} into canonical {@link Face#NORTH} orientation. */
    public static BlockStateData packToCanonicalNorth(BlockStateData worldState, Face sourceBenchFacing) {
        return rotateStateAndPayload(worldState, cwStepsToNorth(sourceBenchFacing), sourceBenchFacing, Face.NORTH);
    }

    /** Expands a canonical {@link Face#NORTH} archive block state onto a bench facing {@code targetBenchFacing}. */
    public static BlockStateData expandFromCanonicalNorth(BlockStateData canonicalState, Face targetBenchFacing) {
        return rotateStateAndPayload(canonicalState, cwStepsFromNorth(targetBenchFacing), Face.NORTH, targetBenchFacing);
    }

    /**
     * Rotates a strong-typed {@link CellPayload} CW by {@code cwSteps} ({@code 0..3}), applying
     * cross-facing longitudinal and {@code reversed} sign flip for {@link BogeyCellData} and
     * {@link HeadCellData.Crh2Head} relative to {@code sourceBenchFacing}.
     */
    public static CellPayload rotatePayload(
            CellPayload payload,
            int cwSteps,
            Face sourceBenchFacing,
            Face targetBenchFacing) {
        if (payload == null) {
            return null;
        }
        int s = normalizeSteps(cwSteps);
        if (s == 0) {
            return payload;
        }
        Face src = normalizeHorizontal(sourceBenchFacing);
        if (payload instanceof BogeyCellData bogey) {
            return rotateBogeyPayload(bogey, s, isXAxis(src));
        }
        if (payload instanceof HeadCellData.Crh2Head crh2) {
            return rotateCrh2HeadPayload(crh2, s, src);
        }
        return payload.rotateCW(s);
    }

    /**
     * Rotates a {@link BogeyCellData} CW by {@code cwSteps}, delegating longitudinal sign transformation
     * to {@link BogeyCellData#rotateCW(int, boolean)} and inverting {@link BogeyCellData#reversed()}
     * whenever the horizontal axis sign flips ({@link #doesAxisSignFlip(int, boolean)}).
     */
    public static BogeyCellData rotateBogeyPayload(BogeyCellData bogey, int cwSteps, boolean sourceAxisIsX) {
        Objects.requireNonNull(bogey, "bogey");
        int s = normalizeSteps(cwSteps);
        if (s == 0) {
            return bogey;
        }
        BogeyCellData rotated = bogey.rotateCW(s, sourceAxisIsX);
        if (doesAxisSignFlip(s, sourceAxisIsX)) {
            rotated = rotated.withReversed(!rotated.reversed());
        }
        return rotated;
    }

    /**
     * Rotates a {@link HeadCellData.Crh2Head} CW by {@code cwSteps} using its pre-rotation facing,
     * delegating longitudinal reorientation to {@link HeadCellData.Crh2Head#rotateCW(int, Face)}
     * and inverting its integrated bogey's {@code reversed} flag whenever the head's axis sign flips.
     */
    public static HeadCellData.Crh2Head rotateCrh2HeadPayload(
            HeadCellData.Crh2Head head, int cwSteps, Face sourceFacing) {
        Objects.requireNonNull(head, "head");
        int s = normalizeSteps(cwSteps);
        if (s == 0) {
            return head;
        }
        Face src = normalizeHorizontal(sourceFacing);
        HeadCellData.Crh2Head rotated = head.rotateCW(s, src);
        if (doesAxisSignFlip(s, isXAxis(src))) {
            BogeyCellData flipped = rotated.bogey().withReversed(!rotated.bogey().reversed());
            rotated = rotated.withBogey(rotated.bogeyEnabled(), flipped);
        }
        return rotated;
    }

    // =========================================================================
    // 5. Attachment & Carriage-Level Batch Rotation Helpers
    // =========================================================================

    /** Rotates an {@link AttachmentData} CW by {@code cwSteps} and updates any embedded anchor cell to {@code rotatedAnchorCell}. */
    public static AttachmentData rotateAttachment(
            AttachmentData attachment, int cwSteps, Cell rotatedAnchorCell) {
        Objects.requireNonNull(attachment, "attachment");
        Objects.requireNonNull(rotatedAnchorCell, "rotatedAnchorCell");
        return attachment.rotateCW(normalizeSteps(cwSteps), rotatedAnchorCell);
    }

    /** Maps and rotates an {@link AttachmentData} from {@code sourceOrigin} to {@code targetOrigin} around Y. */
    public static AttachmentData rotateAttachment(
            AttachmentData attachment,
            Cell sourceOrigin,
            Cell targetOrigin,
            Cell sourceAnchorCell,
            int cwSteps) {
        Objects.requireNonNull(attachment, "attachment");
        Cell rotatedAnchor = mapCell(sourceAnchorCell, sourceOrigin, targetOrigin, cwSteps);
        return rotateAttachment(attachment, cwSteps, rotatedAnchor);
    }

    /** Rotates a carriage-local block map around {@code (0, 0, 0)}, preserving insertion order. */
    public static Map<Cell, BlockStateData> rotateBlockMap(
            Map<Cell, BlockStateData> blocks,
            int cwSteps,
            Face sourceBenchFacing,
            Face targetBenchFacing) {
        Objects.requireNonNull(blocks, "blocks");
        if (blocks.isEmpty()) {
            return Map.of();
        }
        int s = normalizeSteps(cwSteps);
        Map<Cell, BlockStateData> out = new LinkedHashMap<>(blocks.size());
        for (Map.Entry<Cell, BlockStateData> entry : blocks.entrySet()) {
            Cell dstCell = rotateCell(entry.getKey(), s);
            BlockStateData dstState = rotateStateAndPayload(
                    entry.getValue(), s, sourceBenchFacing, targetBenchFacing);
            out.put(dstCell, dstState);
        }
        return Collections.unmodifiableMap(out);
    }

    /** Maps and rotates a world/local block map from {@code sourceOrigin} to {@code targetOrigin}. */
    public static Map<Cell, BlockStateData> rotateBlockMap(
            Map<Cell, BlockStateData> blocks,
            Cell sourceOrigin,
            Cell targetOrigin,
            int cwSteps,
            Face sourceBenchFacing,
            Face targetBenchFacing) {
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(sourceOrigin, "sourceOrigin");
        Objects.requireNonNull(targetOrigin, "targetOrigin");
        if (blocks.isEmpty()) {
            return Map.of();
        }
        int s = normalizeSteps(cwSteps);
        Map<Cell, BlockStateData> out = new LinkedHashMap<>(blocks.size());
        for (Map.Entry<Cell, BlockStateData> entry : blocks.entrySet()) {
            Cell dstCell = mapCell(entry.getKey(), sourceOrigin, targetOrigin, s);
            BlockStateData dstState = rotateStateAndPayload(
                    entry.getValue(), s, sourceBenchFacing, targetBenchFacing);
            out.put(dstCell, dstState);
        }
        return Collections.unmodifiableMap(out);
    }

    /** Maps and rotates a cell-keyed attachment map from {@code sourceOrigin} to {@code targetOrigin}. */
    public static Map<Cell, List<AttachmentData>> rotateAttachmentMap(
            Map<Cell, List<AttachmentData>> attachments,
            Cell sourceOrigin,
            Cell targetOrigin,
            int cwSteps,
            boolean mintNewAttachmentIds) {
        Objects.requireNonNull(attachments, "attachments");
        Objects.requireNonNull(sourceOrigin, "sourceOrigin");
        Objects.requireNonNull(targetOrigin, "targetOrigin");
        if (attachments.isEmpty()) {
            return Map.of();
        }
        int s = normalizeSteps(cwSteps);
        Map<Cell, List<AttachmentData>> out = new LinkedHashMap<>(attachments.size());
        for (Map.Entry<Cell, List<AttachmentData>> entry : attachments.entrySet()) {
            List<AttachmentData> list = entry.getValue();
            if (list == null || list.isEmpty()) {
                continue;
            }
            Cell dstCell = mapCell(entry.getKey(), sourceOrigin, targetOrigin, s);
            List<AttachmentData> bucket = out.computeIfAbsent(dstCell, k -> new ArrayList<>(list.size()));
            for (AttachmentData att : list) {
                AttachmentData rotated = rotateAttachment(att, s, dstCell);
                if (mintNewAttachmentIds) {
                    rotated = rotated.withId(UUID.randomUUID());
                }
                bucket.add(rotated);
            }
        }
        Map<Cell, List<AttachmentData>> immutable = new LinkedHashMap<>(out.size());
        for (Map.Entry<Cell, List<AttachmentData>> entry : out.entrySet()) {
            immutable.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return Collections.unmodifiableMap(immutable);
    }

    /**
     * Rotates an entire {@link BlockSpaceOps.RegionSnapshot} (blocks, cell-anchored attachments, and
     * outside {@link TouchingAttachment}s folded onto their re-anchored host cells) from {@code sourceOrigin}
     * to {@code targetOrigin} using full builder-level cross-facing bogey &amp; head payload rotation.
     */
    public static BlockSpaceOps.RegionSnapshot rotateRegion(
            BlockSpaceOps.RegionSnapshot source,
            Cell sourceOrigin,
            Cell targetOrigin,
            int cwSteps,
            Face sourceBenchFacing,
            Face targetBenchFacing,
            boolean mintNewAttachmentIds) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(sourceOrigin, "sourceOrigin");
        Objects.requireNonNull(targetOrigin, "targetOrigin");
        if (source.isEmpty()) {
            return BlockSpaceOps.RegionSnapshot.EMPTY;
        }
        int s = normalizeSteps(cwSteps);
        Map<Cell, BlockStateData> outBlocks = rotateBlockMap(
                source.blocks(), sourceOrigin, targetOrigin, s, sourceBenchFacing, targetBenchFacing);

        Map<Cell, List<AttachmentData>> outAtts = new LinkedHashMap<>();
        for (Map.Entry<Cell, List<AttachmentData>> entry : source.attachments().entrySet()) {
            Cell dstCell = mapCell(entry.getKey(), sourceOrigin, targetOrigin, s);
            List<AttachmentData> bucket = outAtts.computeIfAbsent(dstCell, k -> new ArrayList<>());
            for (AttachmentData att : entry.getValue()) {
                AttachmentData rotated = rotateAttachment(att, s, dstCell);
                if (mintNewAttachmentIds) {
                    rotated = rotated.withId(UUID.randomUUID());
                }
                bucket.add(rotated);
            }
        }
        for (TouchingAttachment ta : source.outsideAttachments()) {
            Cell dstHost = mapCell(ta.hostCell(), sourceOrigin, targetOrigin, s);
            AttachmentData rotated = rotateAttachment(ta.attachment(), s, dstHost);
            if (mintNewAttachmentIds) {
                rotated = rotated.withId(UUID.randomUUID());
            }
            outAtts.computeIfAbsent(dstHost, k -> new ArrayList<>()).add(rotated);
        }
        return new BlockSpaceOps.RegionSnapshot(outBlocks, outAtts, List.of());
    }
}
