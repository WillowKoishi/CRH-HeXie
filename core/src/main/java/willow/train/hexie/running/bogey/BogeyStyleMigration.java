package willow.train.hexie.running.bogey;

import willow.train.hexie.base.space.BlockId;

/**
 * Keeps saved locomotive and QJ bogey entries readable after renaming and splitting their categories.
 * Verbatim pure-Java port of {@code BogeyStyleMigration}:
 * <ul>
 *   <li>{@code hexie:df11gbogey} + ({@code hexie:qj} | {@code hexie:qj_backward}) -&gt; {@code hexie:steambogey}</li>
 *   <li>{@code hexie:df11gbogey} + ({@code create:small} | {@code hexie:backward}) -&gt; {@code hexie:loco}</li>
 * </ul>
 */
public final class BogeyStyleMigration {
    public static final BlockId LEGACY_STYLE = BlockId.parse("hexie:df11gbogey");
    public static final BlockId LOCO_STYLE = BlockId.parse("hexie:loco");
    public static final BlockId STEAM_STYLE = BlockId.parse("hexie:steambogey");
    public static final BlockId DF11G = BlockId.parse("create:small");
    public static final BlockId DF11G_BACKWARD = BlockId.parse("hexie:backward");
    public static final BlockId QJ = BlockId.parse("hexie:qj");
    public static final BlockId QJ_BACKWARD = BlockId.parse("hexie:qj_backward");

    private BogeyStyleMigration() {}

    public static BlockId normalizeStyle(BlockId style, BlockId size) {
        if (!LEGACY_STYLE.equals(style)) return style;
        if (QJ.equals(size) || QJ_BACKWARD.equals(size)) return STEAM_STYLE;
        if (DF11G.equals(size) || DF11G_BACKWARD.equals(size)) return LOCO_STYLE;
        return style;
    }

    /** String convenience for outermost platform codecs; returns {@code styleId} unchanged if unparseable. */
    public static String normalizeStyleId(String styleId, String sizeId) {
        if (styleId == null || styleId.isEmpty() || sizeId == null || sizeId.isEmpty()) {
            return styleId;
        }
        try {
            BlockId style = BlockId.parse(styleId);
            BlockId size = BlockId.parse(sizeId);
            BlockId normalized = normalizeStyle(style, size);
            return normalized.equals(style) ? styleId : normalized.toString();
        } catch (IllegalArgumentException ignored) {
            return styleId;
        }
    }
}
