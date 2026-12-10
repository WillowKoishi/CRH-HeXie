package willow.train.hexie.compat.aeronautics.simurail;

import com.crystaelix.simurail.api.bogey.BogeyPropertyOverrides;
import com.crystaelix.simurail.api.bogey.BogeyType;
import com.crystaelix.simurail.api.bogey.menu.BogeyEntry;
import com.crystaelix.simurail.api.bogey.menu.BogeyEntryCategory;
import com.crystaelix.simurail.api.bogey.menu.BogeyMenuManager;
import com.crystaelix.simurail.api.bogey.menu.BogeyParentCategory;
import com.crystaelix.simurail.api.track.TrackTypeEntries;
import com.crystaelix.simurail.api.track.TrackTypeEntry;
import com.crystaelix.simurail.content.SimurailTracks;
import com.simibubi.create.content.trains.bogey.BogeySizes;
import com.simibubi.create.content.trains.bogey.BogeyStyle;
import java.util.List;
import net.minecraft.network.chat.Component;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.compat.aeronautics.HexieAeronauticsMod;
import willow.train.hexie.compat.aeronautics.bogey.AeronauticsBogeyStyles;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.consist.model.BogeyGeometry;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/** Registers HeXie's standard track type, 16 bogeys, and axle/wheel overrides with SimuRail. */
public final class HeXieSimurailCompat {
    public static final BogeyEntry DT206 = entry("dt206", AeronauticsBogeyStyles.CRHBOGEY, AeronauticsBogeyStyles.DT206);
    public static final BogeyEntry SKTB200 = entry("sktb200", AeronauticsBogeyStyles.CRHBOGEY, AeronauticsBogeyStyles.SKTB200);
    public static final BogeyEntry CRH1A_MOTOR = entry("crh1a_motor", AeronauticsBogeyStyles.CRHBOGEY, AeronauticsBogeyStyles.CRH1A_MOTOR);
    public static final BogeyEntry CRH1A_TRAILER = entry("crh1a_trailer", AeronauticsBogeyStyles.CRHBOGEY, AeronauticsBogeyStyles.CRH1A_TRAILER);
    public static final BogeyEntry CW2 = entry("cw2", AeronauticsBogeyStyles.HXSTANDARDBOGEY, BogeySizes.SMALL);
    public static final BogeyEntry PK209P = entry("pk209p", AeronauticsBogeyStyles.HXSTANDARDBOGEY, AeronauticsBogeyStyles.PK209P);
    public static final BogeyEntry PK209P_NO_MOTOR = entry("pk209p_no_motor", AeronauticsBogeyStyles.HXSTANDARDBOGEY, AeronauticsBogeyStyles.PK209P_NO_MOTOR);
    public static final BogeyEntry PK209P_BACKWARD = entry("pk209p_backward", AeronauticsBogeyStyles.HXSTANDARDBOGEY, AeronauticsBogeyStyles.PK209P_BACKWARD);
    public static final BogeyEntry SW220K = entry("sw220k", AeronauticsBogeyStyles.HXSTANDARDBOGEY, AeronauticsBogeyStyles.SW220K);
    public static final BogeyEntry SW220K_BACKWARD = entry("sw220k_backward", AeronauticsBogeyStyles.HXSTANDARDBOGEY, AeronauticsBogeyStyles.SW220K_BACKWARD);
    public static final BogeyEntry SW160 = entry("sw160", AeronauticsBogeyStyles.HXSTANDARDBOGEY, AeronauticsBogeyStyles.SW160);
    public static final BogeyEntry DF11G = entry("df11g", AeronauticsBogeyStyles.LOCOBOGEY, BogeySizes.SMALL);
    public static final BogeyEntry DF11G_BACKWARD = entry("df11g_backward", AeronauticsBogeyStyles.LOCOBOGEY, AeronauticsBogeyStyles.BACKWARD);
    public static final BogeyEntry SS7D_FRONT = entry("ss7d_front", AeronauticsBogeyStyles.LOCOBOGEY, AeronauticsBogeyStyles.SS7D_FRONT);
    public static final BogeyEntry QJ = entry("qj", AeronauticsBogeyStyles.STEAMBOGEY, AeronauticsBogeyStyles.QJ);
    public static final BogeyEntry QJ_BACKWARD = entry("qj_backward", AeronauticsBogeyStyles.STEAMBOGEY, AeronauticsBogeyStyles.QJ_BACKWARD);

    public static final BogeyEntryCategory PASSENGER = new BogeyEntryCategory(
            Component.translatable("simurail_bogey_category.hexie.passenger"),
            List.of(CW2, PK209P, PK209P_NO_MOTOR, PK209P_BACKWARD, SW220K, SW220K_BACKWARD, SW160));
    public static final BogeyEntryCategory LOCO = new BogeyEntryCategory(
            Component.translatable("simurail_bogey_category.hexie.loco"),
            List.of(DF11G, DF11G_BACKWARD, SS7D_FRONT));
    public static final BogeyEntryCategory STEAM = new BogeyEntryCategory(
            Component.translatable("simurail_bogey_category.hexie.steam"),
            List.of(QJ, QJ_BACKWARD));
    public static final BogeyEntryCategory EMU = new BogeyEntryCategory(
            Component.translatable("simurail_bogey_category.hexie.emu"),
            List.of(DT206, SKTB200, CRH1A_MOTOR, CRH1A_TRAILER));
    public static final BogeyParentCategory HEXIE = new BogeyParentCategory(
            Component.translatable("simurail_bogey_category.hexie"),
            List.of(PASSENGER, LOCO, STEAM, EMU));

    private HeXieSimurailCompat() {}

    public static void register() {
        registerTrackType();
        BogeyMenuManager.addBogeyCategory(HEXIE);
        BogeyType.setDefault(CreateTrackRegistries.STANDARD_TRACK_TYPE, false, CW2.type());
        configureParameters();
    }

    private static BogeyEntry entry(String id, BogeyStyle style, BogeySizes.BogeySize size) {
        return new BogeyEntry(HexieAeronauticsMod.hexieId(id), new BogeyType(style, size));
    }

    private static void registerTrackType() {
        TrackTypeEntry standard = SimurailTracks.STANDARD;
        TrackTypeEntries.addEntry(new TrackTypeEntry(
                CreateTrackRegistries.STANDARD_TRACK_TYPE,
                Component.translatable("simurail_track_type.hexie.standard"),
                Component.translatable("simurail_track_type.hexie.standard.short"),
                standard.allowInverted(),
                24.15 / 16.0,
                CreateTrackRegistries.STANDARD_SURFACE_HEIGHT,
                standard.lateralMaxSpeedFactor(),
                standard.verticalMaxSpeedFactor(),
                standard.adhesionFactor(),
                () -> CreateTrackRegistries.STANDARD_TRACK.get().defaultBlockState()));
    }

    private static void configureParameters() {
        for (BogeyEntry entry : List.of(
                DT206, SKTB200, CRH1A_MOTOR, CRH1A_TRAILER,
                CW2, PK209P, PK209P_NO_MOTOR, PK209P_BACKWARD, SW220K, SW220K_BACKWARD, SW160,
                DF11G, DF11G_BACKWARD, SS7D_FRONT, QJ, QJ_BACKWARD)) {
            BogeyType type = entry.type();
            BlockId styleId = new BlockId(type.style().id.getNamespace(), type.style().id.getPath());
            BlockId sizeId = new BlockId(type.size().id().getNamespace(), type.size().id().getPath());
            BuiltinBogeyModel model = BuiltinBogeyModel.find(styleId, sizeId);
            if (model == null) {
                throw new IllegalStateException("Missing built-in bogey geometry for SimuRail: " + type);
            }
            configureBogey(type, model.profile().geometry());
        }
    }

    private static void configureBogey(BogeyType type, BogeyGeometry geometry) {
        BogeyPropertyOverrides.setAxleSpacingOverride(type, geometry.axleSpan());
        BogeyPropertyOverrides.setAxleCountOverride(type, geometry.axlePositions().size());
        BogeyPropertyOverrides.setAxlePositionsOverride(type, geometry.axlePositionArray());
        BogeyPropertyOverrides.setWheelRadiusOverride(type, geometry.wheelRadius());
    }
}
