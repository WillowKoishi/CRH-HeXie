package willow.train.hexie.packs.ss7d;

import java.util.List;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.CarbodyVariantRegistry;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.packs.RollingStockPack;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;
import willow.train.hexie.signage.SignTypography;

/**
 * Built-in Z11 {@code ss7d} pack (Shaoshan 7D Bo-Bo-Bo electric locomotive), preserving verbatim:
 * <ul>
 *   <li>6-part head layout delegated to {@link HeadLayoutMath#offset6}.</li>
 *   <li>Integrated knuckle coupler using canonical {@code "hexie:knuckle"} (Dir #4),
 *       {@code allowsAdapters=false}, and {@code maxExtension=0.0} ({@code SS7DHeadBlock.java:131-132}).</li>
 *   <li>Independent 5-field head plate model ({@code digits, bureau, depot, depotVisible, secondEnd})
 *       verbatim to {@code SS7DHeadEntity.java:17-68}.</li>
 *   <li>Bo-Bo-Bo 3-truck arrangement backed by the sole authored SS7D bogey model
 *       {@link BuiltinBogeyModel#SS7D_FRONT} (no separate {@code SS7D_MIDDLE} bogey exists in {@code H:\hexie}).</li>
 * </ul>
 */
public final class Ss7dPack implements RollingStockPack {
    public static final String PACK_ID = "ss7d";
    public static final BlockId HEAD_ID = BlockId.hexie("ss7d_head");
    public static final int HEAD_PARTS = HeadLayoutMath.HEAD6_PARTS;
    public static final int HEAD_ROOT_PART = HeadLayoutMath.HEAD6_ROOT_PART;
    public static final String WHEEL_ARRANGEMENT = "Bo-Bo-Bo";
    public static final int BOGEY_TRUCK_COUNT = 3;

    /** Canonical V3 coupler model &amp; flags verbatim to {@code SS7DHeadBlock.java:123-132} (Dir #4). */
    public static final String HEAD_COUPLER_MODEL = CouplerAdapterRules.KNUCKLE_MODEL;
    public static final boolean HEAD_ALLOWS_ADAPTERS = false;
    public static final boolean HEAD_REQUIRES_READY_STATE = false;
    public static final boolean HEAD_HAS_STATE_DRIVEN_RELEASE = false;
    public static final boolean HEAD_DIRECT_ONLY = false;
    public static final double HEAD_MAX_EXTENSION = 0.0;

    public static boolean allowsAdapters(BlockId id) {
        return false;
    }

    /** Exact rotated cell offset for SS7D 6-part head floor, delegated to {@link HeadLayoutMath#offset6}. */
    public static Cell headPartOffset(int part, Face facing) {
        return HeadLayoutMath.offset6(part, facing);
    }

    public static boolean validUnit(String value) {
        return SignTypography.validSs7dUnit(value);
    }

    public static boolean hasSidePlates(String digits) {
        return !SignTypography.validSs7dDigits(digits) || Integer.parseInt(digits) <= 2;
    }

    public static String depotLabel(String bureau, String depot) {
        String b = (bureau == null || bureau.isBlank()) ? "X" : bureau.strip();
        String d = (depot == null || depot.isBlank()) ? "X" : depot.strip();
        return b + "局" + d + "段";
    }

    public static String endLabel(boolean secondEnd) {
        return secondEnd ? "II" : "I";
    }

    /**
     * Independent 5-field SS7D head plate model verbatim to {@code SS7DHeadEntity.java:17-68}
     * and {@link HeadCellData.Ss7dHead} ({@code digits, bureau, depot, depotVisible, secondEnd}).
     */
    public record HeadPlateSpec(
            String digits,
            String bureau,
            String depot,
            boolean depotVisible,
            boolean secondEnd
    ) {
        public static final String DEFAULT_DIGITS = "0001";
        public static final HeadPlateSpec DEFAULT = new HeadPlateSpec(DEFAULT_DIGITS, "", "", true, false);

        public HeadPlateSpec {
            digits = SignTypography.validSs7dDigits(digits) ? digits : DEFAULT_DIGITS;
            bureau = SignTypography.validSs7dUnit(bureau) ? bureau.strip() : "";
            depot = SignTypography.validSs7dUnit(depot) ? depot.strip() : "";
        }

        /** Backward-compatible 3-arg constructor splitting combined {@code "<bureau>局<depot>段"} into independent fields. */
        public HeadPlateSpec(String fourDigitSerial, String bureauUnit, boolean raisedSidePlates) {
            this(fourDigitSerial, parseBureau(bureauUnit), parseDepot(bureauUnit), true, false);
        }

        public String fourDigitSerial() { return digits; }
        public String bureauUnit() { return depotLabel(); }
        public boolean raisedSidePlates() { return hasSidePlates(); }
        public boolean hasSidePlates() { return Ss7dPack.hasSidePlates(digits); }
        public String depotLabel() { return Ss7dPack.depotLabel(bureau, depot); }
        public String endLabel() { return Ss7dPack.endLabel(secondEnd); }

        public HeadCellData.Ss7dHead toPayload() {
            return new HeadCellData.Ss7dHead(digits, bureau, depot, depotVisible, secondEnd);
        }

        public static HeadPlateSpec fromPayload(HeadCellData.Ss7dHead payload) {
            if (payload == null) return DEFAULT;
            return new HeadPlateSpec(
                    payload.digits(), payload.bureau(), payload.depot(),
                    payload.depotVisible(), payload.secondEnd());
        }

        private static String parseBureau(String combined) {
            if (combined == null || combined.isBlank()) return "";
            String trimmed = combined.strip();
            int ju = trimmed.indexOf('局');
            return ju > 0 ? trimmed.substring(0, ju).strip() : "";
        }

        private static String parseDepot(String combined) {
            if (combined == null || combined.isBlank()) return "";
            String trimmed = combined.strip();
            int ju = trimmed.indexOf('局');
            if (ju < 0) return "";
            int duan = trimmed.indexOf('段', ju + 1);
            String raw = duan > ju ? trimmed.substring(ju + 1, duan) : trimmed.substring(ju + 1);
            return raw.strip();
        }
    }

    private static final List<BlockSpec> BLOCKS = List.of(
            BlockSpec.simple("ss7d_head", BlockKind.HEAD),
            BlockSpec.simple("ss7d_head_floor", BlockKind.HEAD_FLOOR),
            BlockSpec.door("ss7d_door", true),
            BlockSpec.simple("ss7d_floor", BlockKind.FLOOR),
            BlockSpec.panel("ss7d_panel_bottom"),
            BlockSpec.panel("ss7d_panel_top"),
            BlockSpec.simple("ss7d_carport_mid", BlockKind.CARPORT),
            BlockSpec.simple("ss7d_carport_side", BlockKind.CARPORT)
    );

    @Override public String packId() { return PACK_ID; }
    @Override public String displayName() { return "SS7D Electric Locomotive Pack"; }
    @Override public List<BlockSpec> blocks() { return BLOCKS; }
    @Override public List<BlockId> primaryBogeys() { return List.of(BuiltinBogeyModel.SS7D_FRONT.id()); }

    @Override
    public void registerCoreContent(RegistrationContext ctx) {
        ctx.couplers().registerStandardCoupler(
                HEAD_ID, HEAD_COUPLER_MODEL, true,
                0.0, -1.1171875 - 0.5,
                new Point3(0.0, 0.6051 - 0.5, -1.666616875 - 0.5),
                new Point3(0.0, 0.6051 - 0.5, -1.666616875 - 0.5),
                HEAD_MAX_EXTENSION, HEAD_DIRECT_ONLY);
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:ss7d_panels", List.of("hexie:ss7d_panel_bottom", "hexie:ss7d_panel_top")));
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:ss7d_carports", List.of("hexie:ss7d_carport_mid", "hexie:ss7d_carport_side")));
        ctx.carbodyVariants().registerCarriageFlow(new CarbodyVariantRegistry.CarriageFlowEntry(
                "ss7d", "data/hexie/ss7d", "SS7D"));
    }
}
