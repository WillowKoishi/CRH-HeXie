package willow.train.hexie.packs.carriage25;

import java.util.Arrays;
import java.util.List;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.carbody.CarbodyVariantRegistry;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.packs.RollingStockPack;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Built-in Z11 {@code carriage25} pack: modern high-detail 25G DC600V passenger carriage series
 * plus verbatim {@link EndFaceMarkings} (A1-A5 overhaul record &amp; depot parameters).
 */
public final class Carriage25Pack implements RollingStockPack {
    public static final String PACK_ID = "carriage25";
    public static final BlockId ENDFACE_ID = BlockId.hexie("carriage25g_endface_dc600");

    /** Canonical V3 coupler model &amp; flags verbatim to {@code Carriage25GEndFaceBlock}. */
    public static final String ENDFACE_COUPLER_MODEL = CouplerAdapterRules.KNUCKLE_MODEL;
    public static final boolean ENDFACE_ALLOWS_ADAPTERS = true;
    public static final boolean ENDFACE_REQUIRES_READY_STATE = false;
    public static final boolean ENDFACE_HAS_STATE_DRIVEN_RELEASE = false;
    public static final boolean ENDFACE_DIRECT_ONLY = false;
    public static final double ENDFACE_MAX_EXTENSION = 0.5;

    /** Returns whether the given carriage25 coupler block accepts reversible coupler adapters. */
    public static boolean allowsAdapters(BlockId id) {
        return ENDFACE_ID.equals(id) && ENDFACE_ALLOWS_ADAPTERS;
    }

    /**
     * Verbatim pure-Java port of {@code Carriage25EndFaceMarkings}: left carriage basic parameters,
     * right A1-A5 overhaul record, end number, and railway emblem RGB tint (default 0xB82820).
     */
    public record EndFaceMarkings(
            String depot,
            String capacity,
            String tareWeight,
            String loadWeight,
            String totalLength,
            String conversionLength,
            String endNumber,
            List<String> repairDates,
            List<String> repairUnits,
            int emblemColor
    ) {
        public static final int DEFAULT_RED = 0xB82820;
        public static final int REPAIR_ROWS = 5;
        public static final int MAX_FIELD_LENGTH = 24;
        public static final String EMPTY_PLACEHOLDER = "xxx";

        public static final EndFaceMarkings DEFAULT = new EndFaceMarkings(
                "", "", "", "", "", "", "",
                List.of("", "", "", "", ""),
                List.of("", "", "", "", ""),
                DEFAULT_RED);

        public EndFaceMarkings {
            depot = sanitize(depot);
            capacity = sanitize(capacity);
            tareWeight = sanitize(tareWeight);
            loadWeight = sanitize(loadWeight);
            totalLength = sanitize(totalLength);
            conversionLength = sanitize(conversionLength);
            endNumber = sanitize(endNumber);
            repairDates = normalizeRows(repairDates);
            repairUnits = normalizeRows(repairUnits);
            emblemColor &= 0xFFFFFF;
        }

        public static String sanitize(String raw) {
            if (raw == null) return "";
            String cleaned = raw.trim();
            return cleaned.length() > MAX_FIELD_LENGTH ? cleaned.substring(0, MAX_FIELD_LENGTH) : cleaned;
        }

        private static List<String> normalizeRows(List<String> rows) {
            String[] out = new String[REPAIR_ROWS];
            Arrays.fill(out, "");
            if (rows != null) {
                for (int i = 0; i < Math.min(REPAIR_ROWS, rows.size()); i++) {
                    out[i] = sanitize(rows.get(i));
                }
            }
            return List.of(out);
        }

        public static String displayValue(String raw) {
            return raw == null || raw.isBlank() ? EMPTY_PLACEHOLDER : raw;
        }

        public String displayDepot() { return displayValue(depot); }
        public String displayCapacity() { return displayValue(capacity); }
        public String displayTareWeight() { return displayValue(tareWeight); }
        public String displayLoadWeight() { return displayValue(loadWeight); }
        public String displayTotalLength() { return displayValue(totalLength); }
        public String displayConversionLength() { return displayValue(conversionLength); }
        public String displayEndNumber() { return displayValue(endNumber); }
        public String displayRepairDate(int row) { return repairDates.get(row); }
        public String displayRepairUnit(int row) { return repairUnits.get(row); }

        public CouplerCellData.EndFace25gMarkingsData toPayload() {
            return new CouplerCellData.EndFace25gMarkingsData(
                    depot, capacity, tareWeight, loadWeight, totalLength, conversionLength,
                    endNumber, repairDates, repairUnits, emblemColor);
        }

        public static EndFaceMarkings fromPayload(CouplerCellData.EndFace25gMarkingsData payload) {
            if (payload == null) return DEFAULT;
            return new EndFaceMarkings(
                    payload.depot(), payload.capacity(), payload.tareWeight(), payload.loadWeight(),
                    payload.totalLength(), payload.conversionLength(), payload.endNumber(),
                    payload.repairDates(), payload.repairUnits(), payload.emblemColor());
        }
    }

    private static final List<BlockSpec> BLOCKS = List.of(
            BlockSpec.simple("carriage25g_floor_dc600", BlockKind.FLOOR),
            BlockSpec.panel("carriage25g_panel_bottom"),
            BlockSpec.panel("carriage25g_panel_upper"),
            BlockSpec.simple("carriage25g_carport_mid", BlockKind.CARPORT),
            BlockSpec.simple("carriage25g_carport_side", BlockKind.CARPORT),
            BlockSpec.simple("carriage25g_ac_kld29", BlockKind.EQUIPMENT),
            BlockSpec.simple("carriage25g_ac_kld40", BlockKind.EQUIPMENT),
            BlockSpec.simple("carriage25b_roof_vent_a", BlockKind.EQUIPMENT),
            BlockSpec.simple("carriage25b_roof_vent_b", BlockKind.EQUIPMENT),
            BlockSpec.simple("carriage25b_roof_vent_c", BlockKind.EQUIPMENT),
            BlockSpec.simple("carriage25g_foldingdoor_ladder", BlockKind.LADDER),
            BlockSpec.door("carriage25g_folding_door", true),
            BlockSpec.simple("carriage25g_endface_dc600", BlockKind.ENDFACE)
    );

    @Override public String packId() { return PACK_ID; }
    @Override public String displayName() { return "25G DC600V Carriage Pack"; }
    @Override public List<BlockSpec> blocks() { return BLOCKS; }
    @Override public List<BlockId> primaryBogeys() { return List.of(BuiltinBogeyModel.CW2.id(), BuiltinBogeyModel.PK209P.id()); }

    @Override
    public void registerCoreContent(RegistrationContext ctx) {
        ctx.couplers().registerStandardCoupler(
                ENDFACE_ID, ENDFACE_COUPLER_MODEL, true,
                0.0, 0.0515625 - 0.5,
                new Point3(0.0, 0.62541 - 0.5, -0.665625 - 0.5),
                new Point3(0.0, 0.62541 - 0.5, -1.10),
                ENDFACE_MAX_EXTENSION, ENDFACE_DIRECT_ONLY);
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:carriage25g_panels", List.of("hexie:carriage25g_panel_bottom", "hexie:carriage25g_panel_upper")));
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:carriage25g_carports", List.of("hexie:carriage25g_carport_mid", "hexie:carriage25g_carport_side")));
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:carriage25g_ac_units", List.of("hexie:carriage25g_ac_kld29", "hexie:carriage25g_ac_kld40")));
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:carriage25b_roof_vents", List.of("hexie:carriage25b_roof_vent_a",
                        "hexie:carriage25b_roof_vent_b", "hexie:carriage25b_roof_vent_c")));
        ctx.carbodyVariants().registerCarriageFlow(new CarbodyVariantRegistry.CarriageFlowEntry(
                "carriage25g_dc600", "data/hexie/carriage25", "25G DC600V"));
    }
}
