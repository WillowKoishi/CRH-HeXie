package willow.train.hexie.running.bogey;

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
    CRH1A_TRAILER("crh1a_trailer", "crhbogey", "hexie:crh1a_trailer", BuiltinBogeyProfile.CRH1A_TRAILER);

    private final BlockId id, style, size;
    private final BuiltinBogeyProfile profile;

    BuiltinBogeyModel(String id, String style, String size, BuiltinBogeyProfile profile) {
        this.id = BlockId.hexie(id);
        this.style = BlockId.hexie(style);
        this.size = BlockId.parse(size);
        this.profile = profile;
    }

    public BlockId id() { return id; }
    public BlockId style() { return style; }
    public BlockId size() { return size; }
    public BuiltinBogeyProfile profile() { return profile; }

    public String category() {
        return switch (style.path()) {
            case "hxstandardbogey" -> "passenger";
            case "loco" -> "loco";
            case "steambogey" -> "steam";
            case "crhbogey" -> "emu";
            default -> "addon";
        };
    }

    public static BuiltinBogeyModel find(BlockId style, BlockId size) {
        style = BogeyStyleMigration.normalizeStyle(style, size);
        for (var model : values()) {
            if (model.style.equals(style) && model.size.equals(size)) return model;
        }
        return null;
    }
}
