package willow.train.hexie.custom.paint;

import java.util.Arrays;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;

/**
 * Pure-JVM procedural 25G carriage roof default canvases for each {@link RoofPaintSlot},
 * providing an authentic 25G appearance out-of-the-box without requiring OpenGL or resource-pack lookups.
 */
public final class RoofDefaultTextures {
    private RoofDefaultTextures() {}

    public static int[] generateDefaultPixels(RoofPaintSlot slot, int size) {
        int[] px = new int[size * size];
        return switch (slot) {
            case WALL_OUTER -> generateWallOuter(size, px);
            case WALL_INNER -> PaintImageCodec.generateDefault25GBackPixels(size);
            case EAVE_OUTER -> generateEaveOuter(size, px);
            case CEILING_SIDE -> generateCeilingSide(size, px);
            case CEILING_MID -> generateCeilingMid(size, px);
            case AC_DECK_SIDE, AC_DECK_MID -> generateAcDeck(size, px);
            case CROWN_SIDE -> generateCrown(size, px, false);
            case CROWN_MID -> generateCrown(size, px, true);
        };
    }

    /** 25G upper exterior wall: clean light ivory/grey below the orange rain gutter. */
    private static int[] generateWallOuter(int size, int[] px) {
        int base = 0xFFEDEAE0;
        int topTrim = 0xFFD9D5C9;
        int seam = 0xFFE2DFD5;
        int scale = Math.max(1, size / 16);
        for (int y = 0; y < size; y++) {
            int rowColor = (y < scale) ? topTrim : ((y % (4 * scale) == 0) ? seam : base);
            Arrays.fill(px, y * size, (y + 1) * size, rowColor);
        }
        return px;
    }

    /** 25G canted roof shoulder: bright orange lower accent band transitioning to metallic silver-grey. */
    private static int[] generateEaveOuter(int size, int[] px) {
        int upperGrey = 0xFFB8BDC4;
        int lowerOrange = 0xFFE37E26;
        int highlight = 0xFFC7CCD3;
        int splitRow = Math.round(size * (3.6f / 16.0f));
        int bottomRow = Math.round(size * (7.0f / 16.0f));
        for (int y = 0; y < size; y++) {
            int col;
            if (y == 0) col = highlight;
            else if (y < splitRow) col = upperGrey;
            else if (y < bottomRow) col = lowerOrange;
            else col = upperGrey;
            Arrays.fill(px, y * size, (y + 1) * size, col);
        }
        return px;
    }

    /** 25G interior side ceiling: warm cream paneling with subtle vent/luggage-rack strip. */
    private static int[] generateCeilingSide(int size, int[] px) {
        int cream = 0xFFEBE7DC;
        int shade = 0xFFDFDAD0;
        int trim = 0xFFC8C3B8;
        int ventBand = Math.round(size * (4.4f / 16.0f));
        int scale = Math.max(1, size / 16);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int col = cream;
                if (y == ventBand || y == ventBand + scale - 1) {
                    col = trim;
                } else if (y < ventBand) {
                    col = shade;
                } else if (x == 0 || x == size - 1) {
                    col = shade;
                }
                px[y * size + x] = col;
            }
        }
        return px;
    }

    /** 25G center interior ceiling: cream panel with central fluorescent lamp diffuser strip. */
    private static int[] generateCeilingMid(int size, int[] px) {
        int cream = 0xFFEBE7DC;
        int lampEdge = 0xFFC5C9CE;
        int lampGlow = 0xFFF7F8FA;
        int lampStart = Math.round(size * (4.5f / 16.0f));
        int lampEnd = Math.round(size * (7.5f / 16.0f));
        for (int y = 0; y < size; y++) {
            int col = cream;
            if (y == lampStart || y == lampEnd) col = lampEdge;
            else if (y > lampStart && y < lampEnd) col = lampGlow;
            Arrays.fill(px, y * size, (y + 1) * size, col);
        }
        return px;
    }

    /** Exposed AC bay mounting deck (visible when blue crown is toggled OFF via Harmony Wrench). */
    private static int[] generateAcDeck(int size, int[] px) {
        int darkMetal = 0xFF4C5057;
        int rib = 0xFF3E4248;
        int bolt = 0xFF636870;
        int scale = Math.max(1, size / 16);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int col = ((x / scale) % 4 == 0) ? rib : darkMetal;
                if ((y == scale || y == size - 2 * scale) && (x % (4 * scale) == 2 * scale)) {
                    col = bolt;
                }
                px[y * size + x] = col;
            }
        }
        return px;
    }

    /** 25G curved exterior roof crown: weathered sheet steel with subtle transverse seam ribs. */
    private static int[] generateCrown(int size, int[] px, boolean mid) {
        int base = mid ? 0xFF727780 : 0xFF7B808A;
        int rib = mid ? 0xFF646972 : 0xFF6D727B;
        int light = 0xFF888D97;
        int scale = Math.max(1, size / 16);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int col = base;
                if (x < scale) col = rib;
                else if (y < scale && !mid) col = light;
                else if (((x + y) / scale) % 7 == 0 && (x % (2 * scale) == 0)) col = rib;
                px[y * size + x] = col;
            }
        }
        return px;
    }
}
