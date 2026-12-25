package willow.train.hexie.running.bogey;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import willow.train.hexie.base.space.BlockId;

/** One model/profile mapping shared by assembly and optional model adapters. */
public enum BuiltinBogeyModel {
    CW2("cw2", "hxstandardbogey", "create:small", BuiltinBogeyProfile.CW2),
    PK209P("pk209p", "hxstandardbogey", "hexie:pk209p", BuiltinBogeyProfile.PK209P),
    PK209P_NO_MOTOR("pk209p_no_motor", "hxstandardbogey", "hexie:pk209p_no_motor", BuiltinBogeyProfile.PK209P),
    PK209P_BACKWARD("pk209p_backward", "hxstandardbogey", "hexie:pk209p_backward", BuiltinBogeyProfile.PK209P),
    SW220K("sw220k", "hxstandardbogey", "hexie:sw220k", BuiltinBogeyProfile.SW220K),
    SW220K_BACKWARD("sw220k_backward", "hxstandardbogey", "hexie:sw220k_backward", BuiltinBogeyProfile.SW220K),
    SW160("sw160", "hxstandardbogey", "hexie:sw160", BuiltinBogeyProfile.SW160),
    DF11G("df11g", "loco", "create:small", BuiltinBogeyProfile.DF11G),
    DF11G_BACKWARD("df11g_backward", "loco", "hexie:backward", BuiltinBogeyProfile.DF11G),
    SS7D_FRONT("ss7d_front", "loco", "hexie:ss7d_front", BuiltinBogeyProfile.SS7D_FRONT),
    QJ("qj", "steambogey", "hexie:qj", BuiltinBogeyProfile.QJ),
    QJ_BACKWARD("qj_backward", "steambogey", "hexie:qj_backward", BuiltinBogeyProfile.QJ),
    DT206("dt206", "crhbogey", "hexie:dt206", BuiltinBogeyProfile.DT206),
    SKTB200("sktb200", "crhbogey", "hexie:sktb200", BuiltinBogeyProfile.SKTB200),
    CRH1A_MOTOR("crh1a_motor", "crhbogey", "hexie:crh1a_motor", BuiltinBogeyProfile.CRH1A_MOTOR),
    CRH1A_TRAILER("crh1a_trailer", "crhbogey", "hexie:crh1a_trailer", BuiltinBogeyProfile.CRH1A_TRAILER),
    ARTICULATED_PLATE("articulated_plate", "articulated", "hexie:articulated_plate", BuiltinBogeyProfile.ARTICULATED_PLATE, null),
    ARTICULATED_PLATE_AIR_SPRINGS("articulated_plate_air_springs", "articulated", "hexie:articulated_plate_air_springs",
            BuiltinBogeyProfile.ARTICULATED_PLATE, null);

    private static final Map<BlockId, BuiltinBogeyModel> BY_BLOCK;
    private static final Map<String, BuiltinBogeyModel> BY_ID;
    private static final Set<String> STYLE_IDS;

    static {
        Map<BlockId, BuiltinBogeyModel> blocks = new HashMap<>();
        Map<String, BuiltinBogeyModel> ids = new HashMap<>();
        Set<String> styles = new HashSet<>();
        for (BuiltinBogeyModel model : values()) {
            if (model.blockId != null) blocks.put(model.blockId, model);
            ids.put(model.id.toString(), model);
            ids.put(model.id.path(), model);
            styles.add(model.style.toString());
            styles.add(model.style.path());
        }
        styles.add(BogeyStyleMigration.LEGACY_STYLE.toString());
        styles.add(BogeyStyleMigration.LEGACY_STYLE.path());
        BY_BLOCK = Map.copyOf(blocks);
        BY_ID = Map.copyOf(ids);
        STYLE_IDS = Set.copyOf(styles);
    }

    private final BlockId id, blockId, style, size;
    private final BuiltinBogeyProfile profile;

    BuiltinBogeyModel(String id, String style, String size, BuiltinBogeyProfile profile) {
        this(id, style, size, profile, BlockId.hexie("cw2".equals(id) ? "hx_standard_bogey" : id + "_bogey"));
    }

    BuiltinBogeyModel(String id, String style, String size, BuiltinBogeyProfile profile, BlockId blockId) {
        this.id = BlockId.hexie(id);
        this.blockId = blockId;
        this.style = BlockId.hexie(style);
        this.size = BlockId.parse(size);
        this.profile = profile;
    }

    public BlockId id() { return id; }
    /** The legacy host block, or null for attachment-only models. */
    public BlockId blockId() { return blockId; }
    public BlockId style() { return style; }
    public BlockId size() { return size; }
    public BuiltinBogeyProfile profile() { return profile; }

    public String category() {
        return switch (style.path()) {
            case "hxstandardbogey" -> "passenger";
            case "loco" -> "loco";
            case "steambogey" -> "steam";
            case "crhbogey" -> "emu";
            case "articulated" -> BogeyRegistry.CATEGORY_ARTICULATED;
            default -> "addon";
        };
    }

    public static BuiltinBogeyModel forBlock(BlockId blockId) {
        return blockId == null ? null : BY_BLOCK.get(blockId);
    }

    /** Accepts a full model ID or the unqualified names found in older archives. */
    public static BuiltinBogeyModel byId(String id) {
        return id == null ? null : BY_ID.get(id);
    }

    public static boolean isArticulatedPlate(String id) {
        BuiltinBogeyModel model = byId(id);
        return model != null && model.profile == BuiltinBogeyProfile.ARTICULATED_PLATE;
    }

    /** Older saves sometimes hold a style family in the model slot. Keep explicit add-on IDs intact. */
    public static String resolveModelId(String savedId, BogeyType registered, BuiltinBogeyModel builtin,
                                        BlockId fallback) {
        if (savedId != null && !savedId.isBlank()) {
            String id = savedId.trim();
            if (registered == null && builtin == null) return id;
            String lower = id.toLowerCase(Locale.ROOT);
            boolean registeredStyle = registered != null && (lower.equals(registered.styleId().path())
                    || lower.equals(registered.styleId().toString()));
            if (!registeredStyle && !STYLE_IDS.contains(lower)) return id;
        }
        if (registered != null) return registered.id().toString();
        if (builtin != null) return builtin.id.toString();
        return fallback.toString();
    }

    public static BuiltinBogeyModel find(BlockId style, BlockId size) {
        style = BogeyStyleMigration.normalizeStyle(style, size);
        for (var model : values()) {
            if (model.style.equals(style) && model.size.equals(size)) return model;
        }
        return null;
    }
}
