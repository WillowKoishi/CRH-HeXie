package willow.train.hexie.packs.crh1a;

import willow.train.hexie.packs.WindowProfile;
import willow.train.hexie.packs.WindowProfile.Mirror;

import java.util.List;
import java.util.Optional;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.CarbodyVariantRegistry;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.packs.RollingStockPack;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;
import willow.train.hexie.traincontrol.cab.CabTrainControl;
import willow.train.hexie.traincontrol.cab.CabTrainRequest;
import willow.train.hexie.traincontrol.cab.Crh1CabControls;
import willow.train.hexie.traincontrol.cab.Crh1CabHandle;
import willow.train.hexie.traincontrol.cab.TrainControl;

/**
 * Built-in Z11 {@code crh1a} pack (CRH1A EMU), preserving verbatim:
 * <ul>
 *   <li>6-part head layout ({@link HeadLayoutMath#HEAD6_PARTS}, {@link HeadLayoutMath#HEAD6_ROOT_PART}).</li>
 *   <li>Coupler policies shared with {@code CRH1HeadBlock}, {@code CRH1EndFaceBlock},
 *       and {@code ScharfenbergCouplerBlock}.</li>
 *   <li>Thin compatibility facades delegating directly to canonical {@link HeadCellData.Crh1Head},
 *       {@link Crh1CabHandle}, and {@link Crh1CabControls}.</li>
 * </ul>
 */
public final class Crh1aPack implements RollingStockPack {
    @Override
    public WindowProfile windowProfile(String blockPath) {
        return switch (blockPath) {
            case "crh1a_panel_small_window" -> WindowProfile.fixed(8, 18.85, .8, 13, 11.4, 1.8, 3.6, Mirror.NONE);
            case "crh1a_panel_wide_window" -> WindowProfile.fixed(0, 18.85, .8, 21, 11.4, 1.8, 3.6, Mirror.HINGE);
            default -> null;
        };
    }

    public static final String PACK_ID = "crh1a";
    public static final int HEAD_PARTS = HeadLayoutMath.HEAD6_PARTS;
    public static final int HEAD_ROOT_PART = HeadLayoutMath.HEAD6_ROOT_PART;
    public static final int HEAD_LEGACY_BOGEY_PART = HeadLayoutMath.CRH1A_LEGACY_BOGEY_PART;
    public static final double HEAD_CONTACT_HEIGHT = (32.0 - 22.4) / 16.0;
    public static final BlockId HEAD_ID = BlockId.hexie("crh1a_head");
    public static final BlockId SCHARFENBERG_COUPLER_ID = BlockId.hexie("scharfenberg_coupler");
    public static final BlockId ENDFACE_ID = BlockId.hexie("crh1a_endface");

    /** Pure-Java coupler behavior descriptor verbatim to {@code CouplerBlock} overrides. */
    public record CouplerPolicy(
            BlockId blockId,
            String model,
            boolean allowsAdapters,
            boolean requiresReadyState,
            boolean hasStateDrivenRelease,
            boolean directOnly,
            double maxExtension
    ) {}

    /** {@code crh1a_head}: {@code allowsAdapters=false, requiresReadyState=true, hasStateDrivenRelease=true, directOnly=true}. */
    public static final CouplerPolicy HEAD_COUPLER_POLICY = new CouplerPolicy(
            HEAD_ID, CouplerAdapterRules.SCHARFENBERG_MODEL, false, true, true, true, 0.5);

    /** {@code crh1a_endface}: {@code allowsAdapters=true, requiresReadyState=false, hasStateDrivenRelease=false, directOnly=false}. */
    public static final CouplerPolicy ENDFACE_COUPLER_POLICY = new CouplerPolicy(
            ENDFACE_ID, CouplerAdapterRules.CRH1A_SEMIPERMANENT_MODEL, true, false, false, false, 0.5);

    /** {@code scharfenberg_coupler}: {@code allowsAdapters=false, requiresReadyState=false, hasStateDrivenRelease=false, directOnly=true}. */
    public static final CouplerPolicy SCHARFENBERG_COUPLER_POLICY = new CouplerPolicy(
            SCHARFENBERG_COUPLER_ID, CouplerAdapterRules.SCHARFENBERG_MODEL, false, false, false, true, 0.5);

    public static Optional<CouplerPolicy> couplerPolicy(BlockId id) {
        if (HEAD_ID.equals(id)) return Optional.of(HEAD_COUPLER_POLICY);
        if (ENDFACE_ID.equals(id)) return Optional.of(ENDFACE_COUPLER_POLICY);
        if (SCHARFENBERG_COUPLER_ID.equals(id)) return Optional.of(SCHARFENBERG_COUPLER_POLICY);
        return Optional.empty();
    }

    /** Exact rotated cell offset for CRH1A 6-part head floor, delegated to {@link HeadLayoutMath#offset6}. */
    public static Cell headPartOffset(int part, Face facing) {
        return HeadLayoutMath.offset6(part, facing);
    }

    /**
     * Thin compatibility facade delegating CRH1A 32-tick nose cover &amp; coupler extension timeline
     * directly to canonical {@link HeadCellData.Crh1Head} (zero duplicated math).
     */
    public static final class Crh1HeadTimeline {
        public static final double ANIM_DURATION = HeadCellData.Crh1Head.DURATION;
        public static final double ANIM_EXTENSION = HeadCellData.Crh1Head.EXTENSION;

        private Crh1HeadTimeline() {}

        public static float progress(float from, long startTick, boolean targetOpen, double currentTime) {
            return new HeadCellData.Crh1Head(from, startTick, targetOpen).progress(targetOpen, currentTime);
        }

        public static boolean ready(float from, long startTick, boolean targetOpen, double currentTime) {
            return new HeadCellData.Crh1Head(from, startTick, targetOpen).ready(targetOpen, currentTime);
        }

        public static float withdraw(float progress) { return HeadCellData.Crh1Head.withdraw(progress); }
        public static float open(float progress) { return HeadCellData.Crh1Head.open(progress); }
        public static float extension(float progress) { return HeadCellData.Crh1Head.extension(progress); }
    }

    /**
     * Thin compatibility facade delegating CRH1A single-handle cruise/brake control directly to
     * canonical {@link Crh1CabHandle} and {@link Crh1CabControls}.
     */
    public static final class Crh1CabController {
        public static final int EMERGENCY = Crh1CabHandle.EMERGENCY;
        public static final int FULL_SERVICE = Crh1CabHandle.FULL_SERVICE;
        public static final int ZERO = Crh1CabHandle.ZERO;
        public static final int DRIVE = Crh1CabHandle.DRIVE;
        public static final int MAX_NOTCH = Crh1CabHandle.INSTANCE.maxNotch();
        public static final int MAX_TARGET_TENTHS_KMH = 3000;
        public static final double SERVICE_BRAKE_LIMIT = TrainControl.Source.CAB_MANUAL.serviceBrakeLimit();

        public record CabOutput(double traction, double brake, int direction, int targetTenthsKmh,
                                boolean emergency, boolean releaseEmergency) {}

        private Crh1CabController() {}

        public static boolean acceptsNotch(int notch) {
            return Crh1CabHandle.INSTANCE.accepts(notch);
        }

        public static int releasedNotch(int notch) {
            return Crh1CabHandle.INSTANCE.releasedNotch(notch);
        }

        /** Delegates exact CRH1A single-handle operation to canonical {@link Crh1CabControls#operate}. */
        public static CabOutput operate(int previousNotch, int notch, int previousTargetTenthsKmh,
                                        int direction, double speedMps) {
            int dir = direction == -1 ? -1 : 1;
            ControlState before = ControlState.EMPTY
                    .with(Crh1CabHandle.INSTANCE.positionKey(), previousNotch)
                    .with(Crh1CabControls.TARGET_SPEED, previousTargetTenthsKmh);
            ControlState after = before.with(Crh1CabHandle.INSTANCE.positionKey(), notch);
            CabTrainRequest current = new CabTrainRequest(
                    0.0, 0.0, dir, true, false, false,
                    previousNotch == EMERGENCY, false, false);
            CabTrainControl.Result result = Crh1CabControls.INSTANCE.operate(
                    Crh1CabHandle.INSTANCE, notch, before, after, current, speedMps);
            CabTrainRequest req = result.request();
            int target = result.surface().getOrDefault(Crh1CabControls.TARGET_SPEED, -1);
            return new CabOutput(req.power(), req.serviceBrake(), req.reverser(),
                    target, req.emergencyDemand(), req.releaseEmergency());
        }

        /** Computes steady-state cruise output matching canonical {@link Crh1CabControls} gains and limits. */
        public static CabOutput cruiseOutput(int notch, int targetTenthsKmh, int trainDirection,
                                             double speedMps, double handleBrake) {
            if (notch <= ZERO || targetTenthsKmh < 0 || trainDirection == 0) {
                return new CabOutput(0.0, handleBrake, trainDirection, targetTenthsKmh, false, false);
            }
            double directedSpeed = speedMps * trainDirection;
            if (directedSpeed < -0.02) {
                return new CabOutput(0.0, SERVICE_BRAKE_LIMIT, trainDirection, targetTenthsKmh, false, false);
            }
            double error = (targetTenthsKmh / 36.0) - directedSpeed;
            double traction = trainDirection * MathClamp.clamp(error / 0.5, 0.0, 1.0);
            double brake = Math.max(handleBrake, MathClamp.clamp(-error / 1.5, 0.0, SERVICE_BRAKE_LIMIT));
            return new CabOutput(traction, brake, trainDirection, targetTenthsKmh, false, false);
        }
    }

    private static final List<BlockSpec> BLOCKS = List.of(
            BlockSpec.simple("crh1a_head", BlockKind.HEAD),
            BlockSpec.simple("crh1a_head_floor", BlockKind.HEAD_FLOOR),
            BlockSpec.simple("crh1a_driving_console", BlockKind.DRIVING_CONSOLE),
            BlockSpec.simple("crh1a_endface", BlockKind.ENDFACE),
            BlockSpec.simple("crh1a_floor", BlockKind.FLOOR),
            BlockSpec.simple("crh1a_carport_mid", BlockKind.CARPORT),
            BlockSpec.simple("crh1a_carport_side", BlockKind.CARPORT),
            BlockSpec.panel("crh1a_panel_nowindow"),
            BlockSpec.panel("crh1a_panel_small_window"),
            BlockSpec.panel("crh1a_panel_wide_window"),
            BlockSpec.door("crh1a_psg_door", true),
            BlockSpec.simple("crh1a_psg_door_member", BlockKind.DOOR),
            BlockSpec.simple("crh1a_skirt", BlockKind.SKIRT),
            BlockSpec.simple("scharfenberg_coupler", BlockKind.COUPLER)
    );

    @Override public String packId() { return PACK_ID; }
    @Override public String displayName() { return "CRH1A EMU Pack"; }
    @Override public List<BlockSpec> blocks() { return BLOCKS; }
    @Override public List<BlockId> primaryBogeys() {
        return List.of(BuiltinBogeyModel.CRH1A_MOTOR.id(), BuiltinBogeyModel.CRH1A_TRAILER.id());
    }

    @Override
    public void registerCoreContent(RegistrationContext ctx) {
        ctx.couplers().registerStandardCoupler(
                SCHARFENBERG_COUPLER_ID, SCHARFENBERG_COUPLER_POLICY.model(), true,
                0.0, 0.0,
                new Point3(0.0, 0.1, -1.9625),
                new Point3(0.0, 0.1, -1.9625),
                SCHARFENBERG_COUPLER_POLICY.maxExtension(), SCHARFENBERG_COUPLER_POLICY.directOnly());
        Point3 headContact = new Point3(0.0, HEAD_CONTACT_HEIGHT - 0.5,
                -0.5 - 25.0 / 16.0 - HeadCellData.Crh1Head.EXTENSION - 0.5);
        ctx.couplers().registerStandardCoupler(
                HEAD_ID, HEAD_COUPLER_POLICY.model(), true,
                0.0, -0.95,
                headContact, headContact,
                HEAD_COUPLER_POLICY.maxExtension(), HEAD_COUPLER_POLICY.directOnly());
        double efAxisZ = (24.0 - 18.4) / 16.0 - 0.5;
        double efContactY = 10.6 / 16.0 - 0.5;
        double efContactZ = (24.0 - 32.1) / 16.0 - 0.5;
        ctx.couplers().registerStandardCoupler(
                ENDFACE_ID, ENDFACE_COUPLER_POLICY.model(), true,
                0.0, efAxisZ,
                new Point3(0.0, efContactY, -1.0625),
                new Point3(0.0, efContactY, efContactZ),
                ENDFACE_COUPLER_POLICY.maxExtension(), ENDFACE_COUPLER_POLICY.directOnly());
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:crh1a_panels", List.of(
                        "hexie:crh1a_panel_nowindow",
                        "hexie:crh1a_panel_small_window",
                        "hexie:crh1a_panel_wide_window")));
        ctx.carbodyVariants().registerFamily(new CarbodyVariantRegistry.VariantFamily(
                "hexie:crh1a_carports", List.of("hexie:crh1a_carport_mid", "hexie:crh1a_carport_side")));
        ctx.carbodyVariants().registerCarriageFlow(new CarbodyVariantRegistry.CarriageFlowEntry(
                "crh1a", "data/hexie/crh1a", "CRH1A"));
    }
}
