package willow.train.hexie.custom.sticker;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.AnchorKey;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;

/**
 * Pure-Java 6-face mirror + clockwise Y-rotation transform and bounds-capture math for Free Stickers,
 * verbatim to {@code TemplateStickers} and {@code ContraptionStickers}.
 *
 * <p>Transform order matches Minecraft {@code StructureTemplate} and {@code FreePlaceConfig}:
 * {@link MirrorAxis} is applied first, then {@link Rotation90} around the Y axis.
 */
public final class StickerTransform {
    /**
     * Maximum reach (in blocks) of any window or rotated decal from its anchor cell:
     * {@code ceil(max(16 + 16 * 0.5, 16 + 16 / sqrt(2))) = 28}.
     */
    public static final int MAX_STICKER_REACH = StickerData.MAX_STICKER_REACH;

    public static final Cell ZERO_CELL = new Cell(0, 0, 0);

    private StickerTransform() {}

    /** Clockwise horizontal 90-degree rotations around the Y axis (1:1 with vanilla {@code Rotation}). */
    public enum Rotation90 {
        NONE(0),
        CLOCKWISE_90(1),
        CLOCKWISE_180(2),
        COUNTERCLOCKWISE_90(3);

        private final int quarterTurns;

        Rotation90(int quarterTurns) {
            this.quarterTurns = quarterTurns;
        }

        public int quarterTurns() {
            return quarterTurns;
        }

        public Rotation90 inverse() {
            return fromQuarterTurns(4 - quarterTurns);
        }

        public static Rotation90 fromQuarterTurns(int steps) {
            return switch (CellPayload.normalizeQuarterTurns(steps)) {
                case 1 -> CLOCKWISE_90;
                case 2 -> CLOCKWISE_180;
                case 3 -> COUNTERCLOCKWISE_90;
                default -> NONE;
            };
        }

        /** Maps canonical {@link Face#NORTH}-authored orientation to {@code targetFacing}. */
        public static Rotation90 fromFacing(Face targetFacing) {
            if (targetFacing == null) return NONE;
            return switch (targetFacing) {
                case EAST -> CLOCKWISE_90;
                case SOUTH -> CLOCKWISE_180;
                case WEST -> COUNTERCLOCKWISE_90;
                default -> NONE;
            };
        }

        public static Rotation90 fromName(String name) {
            if (name == null) return NONE;
            for (Rotation90 r : values()) {
                if (r.name().equalsIgnoreCase(name)) return r;
            }
            return NONE;
        }
    }

    /** Horizontal mirror modes (1:1 with vanilla {@code Mirror}: {@code LEFT_RIGHT} flips Z, {@code FRONT_BACK} flips X). */
    public enum MirrorAxis {
        NONE,
        LEFT_RIGHT,
        FRONT_BACK;

        public static MirrorAxis fromName(String name) {
            if (name == null) return NONE;
            for (MirrorAxis m : values()) {
                if (m.name().equalsIgnoreCase(name)) return m;
            }
            return NONE;
        }
    }

    /** Mirrors a block face using vanilla {@code Mirror} conventions. */
    public static Face mirrorFace(Face face, MirrorAxis mirror) {
        Objects.requireNonNull(face, "face");
        MirrorAxis m = mirror == null ? MirrorAxis.NONE : mirror;
        if (m == MirrorAxis.LEFT_RIGHT) {
            if (face == Face.NORTH) return Face.SOUTH;
            if (face == Face.SOUTH) return Face.NORTH;
        } else if (m == MirrorAxis.FRONT_BACK) {
            if (face == Face.EAST) return Face.WEST;
            if (face == Face.WEST) return Face.EAST;
        }
        return face;
    }

    /** Rotates a block face clockwise around Y ({@code UP}/{@code DOWN} unchanged). */
    public static Face rotateFace(Face face, Rotation90 rot) {
        Objects.requireNonNull(face, "face");
        Rotation90 r = rot == null ? Rotation90.NONE : rot;
        if (r == Rotation90.NONE || face == Face.UP || face == Face.DOWN) return face;
        Face cur = face;
        for (int i = 0; i < r.quarterTurns(); i++) {
            cur = switch (cur) {
                case NORTH -> Face.EAST;
                case EAST -> Face.SOUTH;
                case SOUTH -> Face.WEST;
                case WEST -> Face.NORTH;
                default -> cur;
            };
        }
        return cur;
    }

    /** Applies mirror first, then CW rotation to a block face. */
    public static Face transformFace(Face face, Rotation90 rot, MirrorAxis mirror) {
        return rotateFace(mirrorFace(face, mirror), rot);
    }

    /**
     * Applies mirror first, then CW Y-rotation to a direction/basis vector verbatim to
     * {@code TemplateStickers.applyMirrorAndRotation}.
     */
    public static Vec transformVec(Vec v, Rotation90 rot, MirrorAxis mirror) {
        Objects.requireNonNull(v, "v");
        double x = v.x();
        double y = v.y();
        double z = v.z();
        MirrorAxis m = mirror == null ? MirrorAxis.NONE : mirror;
        if (m == MirrorAxis.LEFT_RIGHT) {
            z = -z;
        } else if (m == MirrorAxis.FRONT_BACK) {
            x = -x;
        }
        Rotation90 r = rot == null ? Rotation90.NONE : rot;
        return switch (r) {
            case CLOCKWISE_90 -> new Vec(-z, y, x);
            case CLOCKWISE_180 -> new Vec(-x, y, -z);
            case COUNTERCLOCKWISE_90 -> new Vec(z, y, -x);
            default -> new Vec(x, y, z);
        };
    }

    /** Transforms an integer cell coordinate around origin {@code (0, 0, 0)} (mirror first, then CW rotation). */
    public static Cell transformCell(Cell pos, Rotation90 rot, MirrorAxis mirror) {
        return transformCell(pos, rot, mirror, ZERO_CELL);
    }

    /**
     * Transforms an integer cell coordinate verbatim to vanilla {@code StructureTemplate.transform(pos, mirror, rot, pivot)}:
     * mirror about origin first, then rotate around {@code pivot}.
     */
    public static Cell transformCell(Cell pos, Rotation90 rot, MirrorAxis mirror, Cell pivot) {
        Objects.requireNonNull(pos, "pos");
        int x = pos.x();
        int y = pos.y();
        int z = pos.z();
        MirrorAxis m = mirror == null ? MirrorAxis.NONE : mirror;
        boolean mirrored = false;
        if (m == MirrorAxis.LEFT_RIGHT) {
            z = -z;
            mirrored = true;
        } else if (m == MirrorAxis.FRONT_BACK) {
            x = -x;
            mirrored = true;
        }
        Rotation90 r = rot == null ? Rotation90.NONE : rot;
        if (r == Rotation90.NONE) {
            return mirrored ? new Cell(x, y, z) : pos;
        }
        int px = pivot != null ? pivot.x() : 0;
        int pz = pivot != null ? pivot.z() : 0;
        return switch (r) {
            case CLOCKWISE_90 -> new Cell(px + pz - z, y, pz - px + x);
            case CLOCKWISE_180 -> new Cell(px + px - x, y, pz + pz - z);
            case COUNTERCLOCKWISE_90 -> new Cell(px - pz + z, y, px + pz - x);
            default -> new Cell(x, y, z);
        };
    }

    /** Transforms {@code pos} by mirror + rotation around {@code pivot} and adds {@code worldOffset}. */
    public static Cell transformCell(Cell pos, Rotation90 rot, MirrorAxis mirror, Cell pivot, Cell worldOffset) {
        Cell rel = transformCell(pos, rot, mirror, pivot);
        if (worldOffset == null || (worldOffset.x() == 0 && worldOffset.y() == 0 && worldOffset.z() == 0)) {
            return rel;
        }
        return new Cell(rel.x() + worldOffset.x(), rel.y() + worldOffset.y(), rel.z() + worldOffset.z());
    }

    /**
     * Transforms a {@link StickerEntry}'s anchor cell (around origin), facing, planar offsets {@code (offsetU, offsetV)},
     * window {@code (width, height)} swap on 90°/270° UP/DOWN rotations, and decal {@code rotationDegrees}
     * (including mirror reflection sign flip).
     */
    public static StickerEntry transform(StickerEntry entry, Rotation90 rot, MirrorAxis mirror) {
        Objects.requireNonNull(entry, "entry");
        Rotation90 r = rot == null ? Rotation90.NONE : rot;
        MirrorAxis m = mirror == null ? MirrorAxis.NONE : mirror;
        if (r == Rotation90.NONE && m == MirrorAxis.NONE) {
            return entry;
        }
        Cell nextAnchor = transformCell(entry.anchorCell(), r, m, ZERO_CELL);
        return transformOrientationAndParams(entry, r, m, nextAnchor, entry.revision());
    }

    /**
     * Transforms orientation and planar parameters by {@code (rot, mirror)} and places the result on
     * {@code newAnchorCell}, preserving {@code entry.revision()}.
     */
    public static StickerEntry transform(StickerEntry entry, Rotation90 rot, MirrorAxis mirror, Cell newAnchorCell) {
        Objects.requireNonNull(entry, "entry");
        Rotation90 r = rot == null ? Rotation90.NONE : rot;
        MirrorAxis m = mirror == null ? MirrorAxis.NONE : mirror;
        Cell targetAnchor = newAnchorCell == null ? entry.anchorCell() : newAnchorCell;
        if (r == Rotation90.NONE && m == MirrorAxis.NONE) {
            return targetAnchor.equals(entry.anchorCell()) ? entry : entry.withAnchorCell(targetAnchor);
        }
        return transformOrientationAndParams(entry, r, m, targetAnchor, entry.revision());
    }

    /** Transforms orientation and planar parameters while keeping {@code entry.anchorCell()} unchanged. */
    public static StickerEntry transformInPlace(StickerEntry entry, Rotation90 rot, MirrorAxis mirror) {
        Objects.requireNonNull(entry, "entry");
        return transform(entry, rot, mirror, entry.anchorCell());
    }

    /** Rotates {@code entry} clockwise by {@code cwSteps * 90°} around origin (no mirror). */
    public static StickerEntry rotateCW(StickerEntry entry, int cwSteps) {
        return transform(entry, Rotation90.fromQuarterTurns(cwSteps), MirrorAxis.NONE);
    }

    /** Rotates orientation and planar parameters clockwise by {@code cwSteps * 90°} onto {@code newAnchorCell}. */
    public static StickerEntry rotateCW(StickerEntry entry, int cwSteps, Cell newAnchorCell) {
        return transform(entry, Rotation90.fromQuarterTurns(cwSteps), MirrorAxis.NONE, newAnchorCell);
    }

    /**
     * Transforms a template-local sticker for world placement verbatim to {@code TemplateStickers.transformEntry}.
     */
    public static StickerEntry transformForPlacement(StickerEntry localEntry, Rotation90 rot, MirrorAxis mirror,
                                                     Cell pivot, Cell worldOffset) {
        Objects.requireNonNull(localEntry, "localEntry");
        Rotation90 r = rot == null ? Rotation90.NONE : rot;
        MirrorAxis m = mirror == null ? MirrorAxis.NONE : mirror;
        Cell worldAnchor = transformCell(localEntry.anchorCell(), r, m, pivot, worldOffset);
        return transformOrientationAndParams(localEntry, r, m, worldAnchor, localEntry.revision());
    }

    /** Batch port of {@code TemplateStickers.transformForPlacement}. */
    public static List<StickerEntry> transformForPlacement(List<StickerEntry> localEntries,
                                                           Rotation90 rot, MirrorAxis mirror,
                                                           Cell pivot, Cell worldOffset) {
        if (localEntries == null || localEntries.isEmpty()) return List.of();
        List<StickerEntry> out = new ArrayList<>(localEntries.size());
        for (StickerEntry e : localEntries) {
            if (e != null) {
                out.add(transformForPlacement(e, rot, mirror, pivot, worldOffset));
            }
        }
        return List.copyOf(out);
    }

    /**
     * Transforms a carriage-local sticker back into world space on disassembly verbatim to
     * {@code ContraptionStickers.transformEntry}, incrementing {@code revision} by 1.
     */
    public static StickerEntry transformForDisassembly(StickerEntry localEntry, Rotation90 rot, MirrorAxis mirror,
                                                       Cell worldOffset) {
        Objects.requireNonNull(localEntry, "localEntry");
        Rotation90 r = rot == null ? Rotation90.NONE : rot;
        MirrorAxis m = mirror == null ? MirrorAxis.NONE : mirror;
        Cell worldAnchor = transformCell(localEntry.anchorCell(), r, m, ZERO_CELL, worldOffset);
        return transformOrientationAndParams(localEntry, r, m, worldAnchor, localEntry.revision() + 1L);
    }

    /** Batch port of {@code ContraptionStickers.restoreToWorld} transform step. */
    public static List<StickerEntry> transformForDisassembly(List<StickerEntry> localEntries,
                                                             Rotation90 rot, MirrorAxis mirror,
                                                             Cell worldOffset) {
        if (localEntries == null || localEntries.isEmpty()) return List.of();
        List<StickerEntry> out = new ArrayList<>(localEntries.size());
        for (StickerEntry e : localEntries) {
            if (e != null) {
                out.add(transformForDisassembly(e, rot, mirror, worldOffset));
            }
        }
        return List.copyOf(out);
    }

    /** Shifts {@code entry.anchorCell()} into coordinates local to {@code origin} ({@code anchor - origin}). */
    public static StickerEntry localize(StickerEntry entry, Cell origin) {
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(origin, "origin");
        Cell localAnchor = new Cell(
                entry.anchorCell().x() - origin.x(),
                entry.anchorCell().y() - origin.y(),
                entry.anchorCell().z() - origin.z());
        return entry.withAnchorCell(localAnchor);
    }

    /** Shifts {@code entry.anchorCell()} by {@code offset} ({@code anchor + offset}). */
    public static StickerEntry offsetAnchor(StickerEntry entry, Cell offset) {
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(offset, "offset");
        Cell shifted = new Cell(
                entry.anchorCell().x() + offset.x(),
                entry.anchorCell().y() + offset.y(),
                entry.anchorCell().z() + offset.z());
        return entry.withAnchorCell(shifted);
    }

    /**
     * Re-anchors an offset sticker onto a coplanar {@code newAnchorCell} (e.g. a cell inside carriage capture bounds)
     * while adjusting {@code (offsetU, offsetV)} so the sticker's world-space footprint remains identical.
     */
    public static StickerEntry reanchor(StickerEntry entry, Cell newAnchorCell) {
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(newAnchorCell, "newAnchorCell");
        if (newAnchorCell.equals(entry.anchorCell())) return entry;
        Vec delta = new Vec(
                entry.anchorCell().x() - newAnchorCell.x(),
                entry.anchorCell().y() - newAnchorCell.y(),
                entry.anchorCell().z() - newAnchorCell.z());
        float du = (float) delta.dot(StickerData.axisU(entry.facing()));
        float dv = (float) delta.dot(StickerData.axisV(entry.facing()));
        if (entry.mode() == StickerMode.WINDOW) {
            WindowParams w = entry.window();
            return new StickerEntry(entry.id(), newAnchorCell, entry.facing(), StickerMode.WINDOW,
                    w.withOffset(cleanZero(w.offsetU() + du), cleanZero(w.offsetV() + dv)),
                    entry.decal(), entry.revision());
        }
        DecalParams d = entry.decal();
        return new StickerEntry(entry.id(), newAnchorCell, entry.facing(), StickerMode.DECAL,
                entry.window(),
                d.withOffset(cleanZero(d.offsetU() + du), cleanZero(d.offsetV() + dv)),
                entry.revision());
    }

    /**
     * Filters {@code candidates} to all stickers anchored inside or overlapping the inclusive box
     * {@code [minPos, maxPos]}, deduplicated by {@link AnchorKey}, and returns them localized relative
     * to {@code minPos} (verbatim to {@code TemplateStickers.capture}).
     */
    public static List<StickerEntry> captureInBounds(Collection<StickerEntry> candidates, Cell minPos, Cell maxPos) {
        if (candidates == null || candidates.isEmpty() || minPos == null || maxPos == null) {
            return List.of();
        }
        int minX = Math.min(minPos.x(), maxPos.x());
        int minY = Math.min(minPos.y(), maxPos.y());
        int minZ = Math.min(minPos.z(), maxPos.z());
        int maxX = Math.max(minPos.x(), maxPos.x());
        int maxY = Math.max(minPos.y(), maxPos.y());
        int maxZ = Math.max(minPos.z(), maxPos.z());

        Map<AnchorKey, StickerEntry> seen = new LinkedHashMap<>();
        for (StickerEntry e : candidates) {
            if (e == null) continue;
            boolean touches = inside(e.anchorCell(), minX, minY, minZ, maxX, maxY, maxZ);
            if (!touches) {
                for (Cell aff : e.affectedCells()) {
                    if (inside(aff, minX, minY, minZ, maxX, maxY, maxZ)) {
                        touches = true;
                        break;
                    }
                }
            }
            if (touches) {
                seen.putIfAbsent(e.anchorKey(), e);
            }
        }
        if (seen.isEmpty()) return List.of();
        Cell origin = new Cell(minX, minY, minZ);
        List<StickerEntry> localEntries = new ArrayList<>(seen.size());
        for (StickerEntry e : seen.values()) {
            localEntries.add(localize(e, origin));
        }
        return List.copyOf(localEntries);
    }

    /**
     * Captures all stickers anchored on or overlapping any cell in {@code worldCells} (verbatim to
     * {@code ContraptionStickers.captureFromWorld}), deduplicated by {@code id()}, and localizes
     * anchors relative to {@code origin}.
     */
    public static List<StickerEntry> captureByCells(Collection<StickerEntry> candidates, Cell origin, Set<Cell> worldCells) {
        if (candidates == null || candidates.isEmpty() || origin == null || worldCells == null || worldCells.isEmpty()) {
            return List.of();
        }
        Map<UUID, StickerEntry> seen = new LinkedHashMap<>();
        for (StickerEntry e : candidates) {
            if (e == null) continue;
            boolean touches = worldCells.contains(e.anchorCell());
            if (!touches) {
                for (Cell aff : e.affectedCells()) {
                    if (worldCells.contains(aff)) {
                        touches = true;
                        break;
                    }
                }
            }
            if (touches) {
                seen.putIfAbsent(e.id(), e);
            }
        }
        if (seen.isEmpty()) return List.of();
        List<StickerEntry> localEntries = new ArrayList<>(seen.size());
        for (StickerEntry e : seen.values()) {
            localEntries.add(localize(e, origin));
        }
        return List.copyOf(localEntries);
    }

    /**
     * Computes inclusive chunk scan bounds {@code [minCx, maxCx, minCz, maxCz]} padded by
     * {@link #MAX_STICKER_REACH} around {@code [minPos, maxPos]}.
     */
    public static int[] affectedChunkBounds(Cell minPos, Cell maxPos) {
        Objects.requireNonNull(minPos, "minPos");
        Objects.requireNonNull(maxPos, "maxPos");
        int minX = Math.min(minPos.x(), maxPos.x());
        int maxX = Math.max(minPos.x(), maxPos.x());
        int minZ = Math.min(minPos.z(), maxPos.z());
        int maxZ = Math.max(minPos.z(), maxPos.z());
        return new int[]{
                (minX - MAX_STICKER_REACH) >> 4,
                (maxX + MAX_STICKER_REACH) >> 4,
                (minZ - MAX_STICKER_REACH) >> 4,
                (maxZ + MAX_STICKER_REACH) >> 4
        };
    }

    private static StickerEntry transformOrientationAndParams(StickerEntry e, Rotation90 rot, MirrorAxis mirror,
                                                              Cell targetAnchor, long nextRevision) {
        Face oldFacing = e.facing();
        Face newFacing = transformFace(oldFacing, rot, mirror);

        Vec oldU = StickerPlaneMath.axisU(oldFacing);
        Vec oldV = StickerPlaneMath.axisV(oldFacing);
        Vec tU = transformVec(oldU, rot, mirror);
        Vec tV = transformVec(oldV, rot, mirror);
        Vec newU = StickerPlaneMath.axisU(newFacing);
        Vec newV = StickerPlaneMath.axisV(newFacing);

        double uDotNewU = tU.dot(newU);
        double uDotNewV = tU.dot(newV);
        boolean swappedAxes = Math.abs(uDotNewV) > 0.5;

        if (e.mode() == StickerMode.WINDOW) {
            WindowParams w = e.window();
            Vec disp = tU.scale(w.offsetU()).add(tV.scale(w.offsetV()));
            float offU = cleanZero((float) disp.dot(newU));
            float offV = cleanZero((float) disp.dot(newV));
            float width = swappedAxes ? w.height() : w.width();
            float height = swappedAxes ? w.width() : w.height();
            WindowParams nextWin = new WindowParams(
                    w.frameColorRgb(), w.glassColorRgb(), w.glassAlpha(),
                    w.frameThickness(), w.cornerRadius(), width, height, offU, offV);
            return new StickerEntry(e.id(), targetAnchor, newFacing, StickerMode.WINDOW, nextWin, e.decal(), nextRevision);
        }

        DecalParams d = e.decal();
        Vec disp = tU.scale(d.offsetU()).add(tV.scale(d.offsetV()));
        float offU = cleanZero((float) disp.dot(newU));
        float offV = cleanZero((float) disp.dot(newV));
        double extraDeg = Math.toDegrees(Math.atan2(uDotNewV, uDotNewU));
        double baseRot = mirror != MirrorAxis.NONE ? -d.rotationDegrees() : d.rotationDegrees();
        float rotDeg = cleanZero((float) (((baseRot + extraDeg) % 360.0 + 360.0) % 360.0));
        DecalParams nextDecal = new DecalParams(d.imageHash(), d.width(), d.height(), rotDeg, offU, offV);
        return new StickerEntry(e.id(), targetAnchor, newFacing, StickerMode.DECAL, e.window(), nextDecal, nextRevision);
    }

    private static boolean inside(Cell pos, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        return pos.x() >= minX && pos.x() <= maxX
                && pos.y() >= minY && pos.y() <= maxY
                && pos.z() >= minZ && pos.z() <= maxZ;
    }

    private static float cleanZero(float v) {
        return v == 0f ? 0f : v;
    }
}
