package willow.train.hexie.base.space.payload;

import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Package-private pure-Java math, rotation, and text sanitization helpers shared by Z0 payload records.
 */
final class PayloadUtil {
    private PayloadUtil() {}

    static Face rotateFaceCW(Face face, int steps) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        if (face == null) return Face.NORTH;
        if (s == 0 || face == Face.UP || face == Face.DOWN) return face;
        Face cur = face;
        for (int i = 0; i < s; i++) {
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

    static Face facingForQuarterTurns(int steps) {
        return switch (CellPayload.normalizeQuarterTurns(steps)) {
            case 1 -> Face.EAST;
            case 2 -> Face.SOUTH;
            case 3 -> Face.WEST;
            default -> Face.NORTH;
        };
    }

    /** Rotates an integer relative cell offset {@code (x, y, z)} CW around Y origin {@code (0, 0, 0)}. */
    static Cell rotateCellHorizontalCW(Cell cell, int steps) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        return switch (s) {
            case 1 -> new Cell(-cell.z(), cell.y(), cell.x());
            case 2 -> new Cell(-cell.x(), cell.y(), -cell.z());
            case 3 -> new Cell(cell.z(), cell.y(), -cell.x());
            default -> cell;
        };
    }

    /** Rotates a 3D vector CW around the Y axis ({@code (x, y, z) -> (-z, y, x)} per 90-degree step). */
    static Vec rotateVecHorizontalCW(Vec v, int steps) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        return switch (s) {
            case 1 -> new Vec(-v.z(), v.y(), v.x());
            case 2 -> new Vec(-v.x(), v.y(), -v.z());
            case 3 -> new Vec(v.z(), v.y(), -v.x());
            default -> v;
        };
    }

    /** Matches Minecraft {@code Direction.AxisDirection.getStep()}: EAST/SOUTH/UP = +1, WEST/NORTH/DOWN = -1. */
    static int axisDirectionStep(Face face) {
        if (face == null) return -1;
        return switch (face) {
            case EAST, SOUTH, UP -> 1;
            case WEST, NORTH, DOWN -> -1;
        };
    }

    /** Exact pure-Java port of Minecraft {@code Mth.approach(current, target, step)}. */
    static float approach(float current, float target, float step) {
        float absStep = Math.abs(step);
        if (current < target) {
            return Math.min(current + absStep, target);
        }
        return Math.max(current - absStep, target);
    }

    /**
     * Exact pure-Java port of {@code CRH2HeadEntity.clean} / {@code GroundStationSignEntity.clean}:
     * filters ISO control chars, Unicode FORMAT characters, and legacy section sign {@code 0xA7},
     * capping at {@code maxCodePoints}.
     */
    static String cleanControlAndFormat(String raw, int maxCodePoints) {
        if (raw == null || raw.isEmpty() || maxCodePoints <= 0) return "";
        StringBuilder out = new StringBuilder(Math.min(raw.length(), maxCodePoints));
        raw.codePoints()
                .filter(c -> !Character.isISOControl(c) && c != 0xA7 && Character.getType(c) != Character.FORMAT)
                .limit(maxCodePoints)
                .forEach(out::appendCodePoint);
        return out.toString();
    }

    /** Validates a lowercase Minecraft-compatible resource identifier ({@code namespace:path} or {@code path}). */
    static boolean isValidResourceLocation(String raw, int maxLength) {
        if (raw == null || raw.isEmpty() || raw.length() > maxLength) return false;
        int colon = raw.indexOf(':');
        if (colon == 0 || colon == raw.length() - 1) return false;
        if (colon > 0) {
            if (raw.indexOf(':', colon + 1) >= 0) return false;
            return isValidNamespace(raw, 0, colon) && isValidPath(raw, colon + 1, raw.length());
        }
        return isValidPath(raw, 0, raw.length());
    }

    private static boolean isValidNamespace(String s, int start, int end) {
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.';
            if (!ok) return false;
        }
        return end > start;
    }

    private static boolean isValidPath(String s, int start, int end) {
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.' || c == '/';
            if (!ok) return false;
        }
        return end > start;
    }

    static String validSha256OrEmpty(String hash) {
        return hash != null && AssetHash.isValidHex(hash) ? hash : "";
    }

    static float normalizeAngle360(float deg) {
        if (!Float.isFinite(deg)) return 0f;
        float r = deg % 360f;
        return r < 0f ? r + 360f : r;
    }

    static float wrapSigned180(float deg) {
        if (!Float.isFinite(deg)) return 0f;
        float r = ((deg + 180f) % 360f + 360f) % 360f - 180f;
        return Math.abs(r) < 1e-5f ? 0f : r;
    }

    static float clampFinite(float v, float min, float max, float fallback) {
        if (!Float.isFinite(v)) return fallback;
        return MathClamp.clamp(v, min, max);
    }

    static double clampFinite(double v, double min, double max, double fallback) {
        if (!Double.isFinite(v)) return fallback;
        return MathClamp.clamp(v, min, max);
    }

    static Mat4 exactRotationYCW(int cwSteps) {
        return switch (CellPayload.normalizeQuarterTurns(cwSteps)) {
            case 1 -> Mat4.fromAffineRows(0, 0, -1, 0, 0, 1, 0, 0, 1, 0, 0, 0);
            case 2 -> Mat4.fromAffineRows(-1, 0, 0, 0, 0, 1, 0, 0, 0, 0, -1, 0);
            case 3 -> Mat4.fromAffineRows(0, 0, 1, 0, 0, 1, 0, 0, -1, 0, 0, 0);
            default -> Mat4.IDENTITY;
        };
    }

    /**
     * Left-multiplies a ZYX Euler rotation {@code Rz(rz) * Ry(ry) * Rx(rx)} by a horizontal CW Y-rotation
     * {@code Ry(-cwSteps * 90 deg)} and returns exact equivalent ZYX Euler degrees {@code [rx', ry', rz']}.
     */
    static float[] leftRotateZyxEulerCW(float rxDeg, float ryDeg, float rzDeg, int cwSteps) {
        int s = CellPayload.normalizeQuarterTurns(cwSteps);
        if (s == 0) return new float[]{rxDeg, ryDeg, rzDeg};
        if (Math.abs(rzDeg) < 1e-6f) {
            return new float[]{rxDeg, wrapSigned180(ryDeg - s * 90f), 0f};
        }
        Mat4 local = Mat4.rotationZ(Math.toRadians(rzDeg))
                .mul(Mat4.rotationY(Math.toRadians(ryDeg)))
                .mul(Mat4.rotationX(Math.toRadians(rxDeg)));
        return extractZyxEulerDegrees(exactRotationYCW(s).mul(local));
    }

    /**
     * Conjugates a ZYX Euler rotation by horizontal CW Y-rotation:
     * {@code Ry(-cwSteps * 90 deg) * Rz(rz) * Ry(ry) * Rx(rx) * Ry(+cwSteps * 90 deg)},
     * preserving pure-Y rotations identically (even beyond 180 deg) for swinging door keyframes.
     */
    static float[] conjugateZyxEulerCW(float rxDeg, float ryDeg, float rzDeg, int cwSteps) {
        int s = CellPayload.normalizeQuarterTurns(cwSteps);
        if (s == 0 || (Math.abs(rxDeg) < 1e-6f && Math.abs(rzDeg) < 1e-6f)) {
            return new float[]{rxDeg, ryDeg, rzDeg};
        }
        Mat4 local = Mat4.rotationZ(Math.toRadians(rzDeg))
                .mul(Mat4.rotationY(Math.toRadians(ryDeg)))
                .mul(Mat4.rotationX(Math.toRadians(rxDeg)));
        Mat4 conj = exactRotationYCW(s).mul(local).mul(exactRotationYCW(4 - s));
        return extractZyxEulerDegrees(conj);
    }

    /** Extracts exact ZYX Euler angles (degrees) from an orthonormal rotation matrix {@code Rz * Ry * Rx}. */
    static float[] extractZyxEulerDegrees(Mat4 m) {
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

    private static float snapZeroDeg(float deg) {
        return Math.abs(deg) < 1e-4f ? 0f : deg;
    }

    /** Exact planar U axis for a block face, matching {@code StickerPlaneMath.axisU}. */
    static Vec stickerAxisU(Face face) {
        return switch (face) {
            case NORTH -> new Vec(-1, 0, 0);
            case SOUTH -> new Vec(1, 0, 0);
            case EAST -> new Vec(0, 0, -1);
            case WEST -> new Vec(0, 0, 1);
            case UP, DOWN -> new Vec(1, 0, 0);
        };
    }

    /** Exact planar V axis for a block face, matching {@code StickerPlaneMath.axisV}. */
    static Vec stickerAxisV(Face face) {
        return switch (face) {
            case UP -> new Vec(0, 0, -1);
            case DOWN -> new Vec(0, 0, 1);
            default -> new Vec(0, 1, 0);
        };
    }
}
