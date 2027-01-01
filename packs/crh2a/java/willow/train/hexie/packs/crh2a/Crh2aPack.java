package willow.train.hexie.packs.crh2a;

import willow.train.hexie.packs.WindowProfile;
import willow.train.hexie.packs.WindowProfile.Mirror;

import java.util.List;
import java.util.Optional;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.CarbodyVariantRegistry;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.packs.RollingStockPack;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;
import willow.train.hexie.signage.SignTypography;

/**
 * Built-in Z11 {@code crh2a} pack (CRH2A Harmony EMU), preserving verbatim:
 * <ul>
 *   <li>45-part multi-block head layout delegated to {@link HeadLayoutMath#offset45}
 *       ({@code PARTS=45, ROOT_PART=42, BOGEY_PART=17}), with zero Simurail {@code PhysicalHead} blocks.</li>
 *   <li>The automatic and end-face couplers accept adapters. The reversible rescue adapter
 *       targets {@code hexie:knuckle}.</li>
 * </ul>
 */
public final class Crh2aPack implements RollingStockPack {
    @Override
    public WindowProfile windowProfile(String blockPath) {
        return switch (blockPath) {
            case "crh2a_panel_small_window" -> WindowProfile.fixed(8, 18.5, 1.8, 11, 10, 1.8, 2.4, Mirror.NONE);
            case "crh2a_panel_wide_window" -> WindowProfile.fixed(0, 18.5, 1.8, 21, 10, 1.8, 2.4, Mirror.HINGE);
            default -> null;
        };
    }

    public static final String PACK_ID = "crh2a";
    public static final int HEAD_PARTS = HeadLayoutMath.HEAD45_PARTS;
    public static final int HEAD_ROOT_PART = HeadLayoutMath.HEAD45_ROOT_PART;
    public static final int HEAD_BOGEY_PART = HeadLayoutMath.CRH2A_BOGEY_PART;
    public static final BlockId AUTO_COUPLER_ID = BlockId.hexie("crh2a_auto_coupler");
    public static final BlockId ENDFACE_ID = BlockId.hexie("crh2a_endface");
    public static final String RESCUE_ADAPTER_ID = CouplerAdapterRules.RESCUE_COUPLER_ID;
    public static final double RESCUE_ADAPTER_THICKNESS = CouplerAdapterRules.RESCUE_ADAPTER_THICKNESS;
    public static final double RESCUE_ADAPTER_VERTICAL_OFFSET = CouplerAdapterRules.RESCUE_ADAPTER_OFFSET_Y;

    /** Pure-Java coupler behavior descriptor verbatim to {@code ModelCouplerBlock} / {@code CRH2EndFaceBlock}. */
    public record CouplerPolicy(
            BlockId blockId,
            String model,
            boolean allowsAdapters,
            boolean requiresReadyState,
            boolean hasStateDrivenRelease,
            boolean directOnly,
            double maxExtension
    ) {}

    /** {@code crh2a_auto_coupler}: {@code allowsAdapters=true}. */
    public static final CouplerPolicy AUTO_COUPLER_POLICY = new CouplerPolicy(
            AUTO_COUPLER_ID, CouplerAdapterRules.AUTO_MODEL, true, false, false, false, 0.5);

    /** The end face inherits adapter support from {@code CouplerBlock}. */
    public static final CouplerPolicy ENDFACE_COUPLER_POLICY = new CouplerPolicy(
            ENDFACE_ID, CouplerAdapterRules.CRH2_SEMIAUTO_MODEL, true, false, false, false, 0.5);

    public static Optional<CouplerPolicy> couplerPolicy(BlockId id) {
        if (AUTO_COUPLER_ID.equals(id)) return Optional.of(AUTO_COUPLER_POLICY);
        if (ENDFACE_ID.equals(id)) return Optional.of(ENDFACE_COUPLER_POLICY);
        return Optional.empty();
    }

    /** Exact Ref {@code CRH2HeadEntity.clean}: strips ISO control, Unicode FORMAT, and § (max 32). */
    public static String cleanHeadNumber(String raw) {
        return SignTypography.clean(raw, SignTypography.MAX_HEAD_NUMBER);
    }

    /** Exact rotated cell offset for CRH2A 45-part head floor, delegated to {@link HeadLayoutMath#offset45}. */
    public static Cell headPartOffset(int index, Face facing) {
        return HeadLayoutMath.offset45(index, facing);
    }

    /** Mirrors the CRH2A head floor using {@link HeadLayoutMath#mirrorPart45}. */
    public static int mirrorHeadPart(int index) {
        return HeadLayoutMath.mirrorPart45(index);
    }

    private static final List<BlockSpec> BLOCKS = List.of(
            BlockSpec.simple("crh2a_head", BlockKind.HEAD),
            BlockSpec.simple("crh2a_head_floor", BlockKind.HEAD_FLOOR),
            BlockSpec.simple("crh2a_driving_console", BlockKind.DRIVING_CONSOLE),
            BlockSpec.simple("crh2a_nonstandard_driving_console", BlockKind.DRIVING_CONSOLE),
            BlockSpec.simple("crh2a_driver_seat", BlockKind.SEAT),
            BlockSpec.simple("crh2a_cab_seat", BlockKind.SEAT),
            BlockSpec.door("crh2a_cab_door", true),
            BlockSpec.door("crh2a_passenger_door", true),
            BlockSpec.door("crh2a_passenger_door_wide", true),
            BlockSpec.simple("crh2a_endface", BlockKind.ENDFACE),
            BlockSpec.simple("crh2a_floor", BlockKind.FLOOR),
            BlockSpec.panel("crh2a_panel_nowindow"),
            BlockSpec.panel("crh2a_panel_nowindow_thick"),
            BlockSpec.panel("crh2a_panel_small_window"),
            BlockSpec.panel("crh2a_panel_wide_window"),
            BlockSpec.simple("crh2a_carport_side", BlockKind.CARPORT),
            BlockSpec.simple("crh2a_carport_mid_antenna", BlockKind.CARPORT),
            BlockSpec.simple("crh2a_skirt_normal", BlockKind.SKIRT),
            BlockSpec.simple("crh2a_skirt_forbogey", BlockKind.SKIRT),
            BlockSpec.simple("crh2a_auto_coupler", BlockKind.COUPLER),
            BlockSpec.simple("crh2a_electronic_signage", BlockKind.EQUIPMENT),
            BlockSpec.simple("crh2a_carriage_number_display", BlockKind.EQUIPMENT)
    );

    @Override public String packId() { return PACK_ID; }
    @Override public String displayName() { return "CRH2A EMU Pack"; }
    @Override public List<BlockSpec> blocks() { return BLOCKS; }
    @Override public List<BlockId> primaryBogeys() {
        return List.of(BuiltinBogeyModel.DT206.id(), BuiltinBogeyModel.SKTB200.id());
    }

    @Override
    public void registerCoreContent(RegistrationContext ctx) {
        ctx.couplers().registerStandardCoupler(
                AUTO_COUPLER_ID, AUTO_COUPLER_POLICY.model(), true,
                0.0, 0.3125,
                new Point3(0.0, 0.2625, -0.7140625),
                new Point3(0.0, 0.2625, -0.7140625),
                AUTO_COUPLER_POLICY.maxExtension(), AUTO_COUPLER_POLICY.directOnly());
        ctx.couplers().registerStandardCoupler(
                ENDFACE_ID, ENDFACE_COUPLER_POLICY.model(), true,
                0.0, -0.08125,
                new Point3(0.0, -0.05, -0.875),
                new Point3(0.0, -0.05, -0.8125),
                ENDFACE_COUPLER_POLICY.maxExtension(), ENDFACE_COUPLER_POLICY.directOnly());
        ctx.couplers().registerStandardAdapter(
                RESCUE_ADAPTER_ID,
                CouplerAdapterRules.AUTO_MODEL,
                CouplerAdapterRules.KNUCKLE_MODEL,
                RESCUE_ADAPTER_THICKNESS,
                CouplerAdapterRules.RESCUE_ADAPTER_OFFSET);
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:crh2a_panels", List.of(
                        "hexie:crh2a_panel_nowindow",
                        "hexie:crh2a_panel_nowindow_thick",
                        "hexie:crh2a_panel_small_window",
                        "hexie:crh2a_panel_wide_window")));
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:crh2a_skirts", List.of("hexie:crh2a_skirt_normal", "hexie:crh2a_skirt_forbogey")));
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:crh2a_doors", List.of("hexie:crh2a_passenger_door", "hexie:crh2a_passenger_door_wide", "hexie:crh2a_cab_door")));
        ctx.carbodyVariants().registerCarriageFlow(new CarbodyVariantRegistry.CarriageFlowEntry(
                "crh2a", "data/hexie/crh2a", "CRH2A"));
    }
}
