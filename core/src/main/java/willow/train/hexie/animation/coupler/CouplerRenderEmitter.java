package willow.train.hexie.animation.coupler;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;

/**
 * Pure-Java Z4 coupler, cover, knuckle, and rescue-adapter emitter reproducing verbatim:
 * {@code JanneyCouplerRenderer}, {@code CoveredCouplerRenderer}, {@code RescueCouplerRenderer},
 * {@code CRH1HeadCouplerRenderer}, and {@code PartialCouplerRenderer}, using exact authored
 * pivot coordinates from {@code *_coupler_geometry.json}.
 */
public final class CouplerRenderEmitter {
    public static final String JANNEY_BASE = "hexie:block/coupler/general_janney/base";
    public static final String JANNEY_BODY = "hexie:block/coupler/general_janney/body";
    public static final String JANNEY_KNUCKLE = "hexie:block/coupler/general_janney/knuckle";
    public static final String JANNEY_BODY_PIN = "hexie:block/coupler/general_janney/body_pin";
    public static final String JANNEY_KNUCKLE_PIN = "hexie:block/coupler/general_janney/knuckle_pin";

    public static final String CRH2_AUTO_BASE = "hexie:block/crh2a/auto_coupler/base";
    public static final String CRH2_AUTO_ARM = "hexie:block/crh2a/auto_coupler/arm";
    public static final String CRH2_AUTO_COVER_LEFT = "hexie:block/crh2a/auto_coupler/cover_left";
    public static final String CRH2_AUTO_COVER_RIGHT = "hexie:block/crh2a/auto_coupler/cover_right";

    public static final String SCHARFENBERG_ARM = "hexie:block/crh1a/head/standalone_arm";

    public static final String RESCUE_BODY = "hexie:block/coupler/crh2a_rescue/body";
    public static final String RESCUE_KNUCKLE = "hexie:block/coupler/crh2a_rescue/knuckle";

    public static final String CRH1_HEAD_COVER_UPPER = "hexie:block/crh1a/head/cover_upper";
    public static final String CRH1_HEAD_COVER_LOWER = "hexie:block/crh1a/head/cover_lower";
    public static final String CRH1_HEAD_COUPLER_REAR = "hexie:block/crh1a/head/coupler_rear";
    public static final String CRH1_HEAD_COUPLER_FRONT = "hexie:block/crh1a/head/coupler_front";

    public static final String SS7D_HEAD_HOOK = "hexie:block/locos/ss7d/head/hook";
    public static final String SS7D_HEAD_KNUCKLE = "hexie:block/locos/ss7d/head/knuckle";
    public static final String SS7D_HEAD_SIDE_PLATES = "hexie:block/locos/ss7d/head/side_plates";

    public static final String CRH2_END_COUPLER = "hexie:block/crh2a/endface/coupler";
    public static final String CRH2_END_BELLOWS_LEFT = "hexie:block/crh2a/endface/bellows_left";
    public static final String CRH2_END_BELLOWS_RIGHT = "hexie:block/crh2a/endface/bellows_right";
    public static final String CRH2_END_BELLOWS_TOP = "hexie:block/crh2a/endface/bellows_top";
    public static final String CRH2_END_BELLOWS_BOTTOM = "hexie:block/crh2a/endface/bellows_bottom";
    public static final String CRH2_END_CABLE_TILTED = "hexie:block/crh2a/endface/cable_tilted";
    public static final String CRH2_END_CABLE_HORIZONTAL = "hexie:block/crh2a/endface/cable_horizontal";

    public static final String CRH1_END_COUPLER = "hexie:block/crh1a/endface/coupler";
    public static final String CRH1_END_BELLOWS_LEFT = "hexie:block/crh1a/endface/bellows_left";
    public static final String CRH1_END_BELLOWS_RIGHT = "hexie:block/crh1a/endface/bellows_right";
    public static final String CRH1_END_BELLOWS_TOP = "hexie:block/crh1a/endface/bellows_top";
    public static final String CRH1_END_BELLOWS_BOTTOM = "hexie:block/crh1a/endface/bellows_bottom";

    public static final String CARRIAGE25_END_COUPLER = "hexie:block/carriage25/25g/endface/coupler";
    public static final String CARRIAGE25_END_DOOR = "hexie:block/carriage25/25g/endface/door";
    public static final String CARRIAGE25_END_BELLOWS_LEFT = "hexie:block/carriage25/25g/endface/bellows_left";
    public static final String CARRIAGE25_END_BELLOWS_RIGHT = "hexie:block/carriage25/25g/endface/bellows_right";
    public static final String CARRIAGE25_END_BELLOWS_TOP = "hexie:block/carriage25/25g/endface/bellows_top";
    public static final String CARRIAGE25_END_BELLOWS_BOTTOM = "hexie:block/carriage25/25g/endface/bellows_bottom";
    public static final String CARRIAGE25_END_CABLE_EMPTY = "hexie:block/carriage25/25g/endface/cable_empty";
    public static final String CARRIAGE25_END_CABLE_DC600 = "hexie:block/carriage25/25g/endface/cable_dc600";
    public static final String CARRIAGE25_END_CABLE_CONTROL = "hexie:block/carriage25/25g/endface/cable_control";
    public static final String CARRIAGE25_END_CABLE_110V = "hexie:block/carriage25/25g/endface/cable_110v";
    public static final String CARRIAGE25_END_AIR_HOSE = "hexie:block/carriage25/25g/endface/air_hose";

    // Exact authored geometry constants from resources/**/data/hexie/*_coupler_geometry.json
    private static final double JANNEY_KNUCKLE_X = 0.583220625;
    private static final double JANNEY_KNUCKLE_Z = 0.576061875;
    private static final double JANNEY_KNUCKLE_ANGLE_DEG = -55.0;
    private static final Vec JANNEY_ARM_ORIGIN = new Vec(0.5, 0.6051, 1.049429375);

    private static final double CRH2_COVER_AXIS_X = 0.5;
    private static final double CRH2_COVER_AXIS_Z = 0.375;
    private static final double CRH2_COVER_ANGLE_DEG = 60.0;
    private static final Vec CRH2_ARM_ORIGIN = new Vec(0.5, 0.7625, 0.8125);
    private static final Vec CRH2_CONTACT = new Vec(0.5, 0.7625, -0.2140625);

    private static final Vec RESCUE_CONTACT = new Vec(-0.00040375, -0.1574, -0.294705625);
    private static final double RESCUE_KNUCKLE_X = 0.082816875;
    private static final double RESCUE_KNUCKLE_Z = -0.21864375;
    private static final double RESCUE_KNUCKLE_ANGLE_DEG = -55.0;

    // Exact integrated coupler arm pivots from Ref *_endface / *_head geometry
    public static final Vec CRH2_END_ARM_ORIGIN = new Vec(0.5, 0.45, 0.41875);
    public static final Vec CRH1_END_ARM_ORIGIN = new Vec(0.5, 10.6 / 16.0, (24.0 - 18.4) / 16.0);
    public static final Vec CARRIAGE25_END_ARM_ORIGIN = new Vec(0.5, 0.6265625, 0.0515625);
    public static final Vec SS7D_HEAD_ARM_ORIGIN = new Vec(0.5, 0.6051, -1.1171875);
    private static final double SS7D_KNUCKLE_X = 0.5;
    private static final double SS7D_KNUCKLE_Z = -1.507334375;
    private static final double SS7D_KNUCKLE_ANGLE_DEG = -55.0;
    private static final Vec JANNEY_CONTACT = new Vec(0.5, 0.6051, 0.5);
    /** Block-corner NORTH contact point for 25G DC600V ({@code Carriage25GEndFaceBlock.CONTACT + (0.5, 0.5, 0.5)}). */
    public static final Vec CARRIAGE25_CONTACT = new Vec(0.5, 0.62541, -0.60);

    private static final List<String> ALL_REQUIRED_MODELS = List.of(
            JANNEY_BASE, JANNEY_BODY, JANNEY_KNUCKLE, JANNEY_BODY_PIN, JANNEY_KNUCKLE_PIN,
            CRH2_AUTO_BASE, CRH2_AUTO_ARM, CRH2_AUTO_COVER_LEFT, CRH2_AUTO_COVER_RIGHT,
            SCHARFENBERG_ARM, RESCUE_BODY, RESCUE_KNUCKLE,
            CRH1_HEAD_COVER_UPPER, CRH1_HEAD_COVER_LOWER, CRH1_HEAD_COUPLER_REAR, CRH1_HEAD_COUPLER_FRONT,
            SS7D_HEAD_HOOK, SS7D_HEAD_KNUCKLE, SS7D_HEAD_SIDE_PLATES,
            CRH2_END_COUPLER, CRH2_END_BELLOWS_LEFT, CRH2_END_BELLOWS_RIGHT, CRH2_END_BELLOWS_TOP, CRH2_END_BELLOWS_BOTTOM,
            CRH2_END_CABLE_TILTED, CRH2_END_CABLE_HORIZONTAL,
            CRH1_END_COUPLER, CRH1_END_BELLOWS_LEFT, CRH1_END_BELLOWS_RIGHT, CRH1_END_BELLOWS_TOP, CRH1_END_BELLOWS_BOTTOM,
            CARRIAGE25_END_COUPLER, CARRIAGE25_END_DOOR,
            CARRIAGE25_END_BELLOWS_LEFT, CARRIAGE25_END_BELLOWS_RIGHT, CARRIAGE25_END_BELLOWS_TOP, CARRIAGE25_END_BELLOWS_BOTTOM,
            CARRIAGE25_END_CABLE_EMPTY, CARRIAGE25_END_CABLE_DC600, CARRIAGE25_END_CABLE_CONTROL, CARRIAGE25_END_CABLE_110V,
            CARRIAGE25_END_AIR_HOSE,
            InterCarriageVisualEmitter.CR200J_FAIRING_LEFT, InterCarriageVisualEmitter.CR200J_FAIRING_RIGHT,
            InterCarriageVisualEmitter.CR200J_WIND_SHIELD_1, InterCarriageVisualEmitter.CR200J_WIND_SHIELD_2
    );

    private CouplerRenderEmitter() {}

    public static List<String> allRequiredModelPaths() {
        return ALL_REQUIRED_MODELS;
    }

    /** Emits world-placed coupler parts (base + body/arm + animated knuckle or covers + optional mounted rescue adapter). */
    public static List<ModelPartRef> emitWorldCoupler(String couplerModelId, Face facing,
                                                      float coverOrKnuckleProgress, String mountedAdapterId,
                                                      boolean includeStaticBlockBody) {
        return emitWorldCoupler(couplerModelId, facing, coverOrKnuckleProgress, mountedAdapterId,
                coverOrKnuckleProgress, includeStaticBlockBody);
    }

    public static List<ModelPartRef> emitWorldCoupler(String couplerModelId, Face facing,
                                                      float coverOrKnuckleProgress, String mountedAdapterId,
                                                      float adapterKnuckleProgress, boolean includeStaticBlockBody) {
        Mat4 root = blockFacingTransform(facing);
        String key = couplerModelId == null ? "janney" : couplerModelId.toLowerCase(Locale.ROOT);
        List<ModelPartRef> out = new ArrayList<>(8);

        if (key.contains("crh2_auto") || key.contains("crh2a_auto") || key.contains("tightlock")) {
            if (includeStaticBlockBody) {
                add(out, CRH2_AUTO_BASE, root);
                add(out, CRH2_AUTO_ARM, root);
            }
            add(out, CRH2_AUTO_COVER_LEFT, root.mul(CouplerCoverKinematics.hingedCover(
                    CRH2_COVER_AXIS_X, CRH2_COVER_AXIS_Z, CRH2_COVER_ANGLE_DEG, coverOrKnuckleProgress, true)));
            add(out, CRH2_AUTO_COVER_RIGHT, root.mul(CouplerCoverKinematics.hingedCover(
                    CRH2_COVER_AXIS_X, CRH2_COVER_AXIS_Z, CRH2_COVER_ANGLE_DEG, coverOrKnuckleProgress, false)));
            if (mountedAdapterId != null && mountedAdapterId.contains("rescue")) {
                emitRescueAdapter(out, root.mul(Mat4.translation(CRH2_CONTACT)), false, adapterKnuckleProgress);
            }
        } else if (key.contains("scharfenberg")) {
            if (includeStaticBlockBody) {
                add(out, SCHARFENBERG_ARM, root);
            }
        } else if (key.contains("crh2_semiauto") || key.contains("crh2a_endface")) {
            if (includeStaticBlockBody) add(out, CRH2_END_COUPLER, root);
        } else if (key.contains("crh1a_semipermanent") || key.contains("crh1a_endface")) {
            if (includeStaticBlockBody) add(out, CRH1_END_COUPLER, root);
        } else if (key.contains("carriage25g_endface")) {
            if (includeStaticBlockBody) add(out, CARRIAGE25_END_COUPLER, root);
            if (mountedAdapterId != null && mountedAdapterId.contains("rescue")) {
                emitRescueAdapter(out, root.mul(Mat4.translation(CARRIAGE25_CONTACT)), true, adapterKnuckleProgress);
            }
        } else {
            // Standard Janney / Universal coupler
            if (includeStaticBlockBody) {
                add(out, JANNEY_BASE, root);
                add(out, JANNEY_BODY, root);
                add(out, JANNEY_BODY_PIN, root);
                add(out, JANNEY_KNUCKLE_PIN, root);
            }
            Mat4 knuckle = root.mul(Mat4.translation(JANNEY_KNUCKLE_X, 0.0, JANNEY_KNUCKLE_Z))
                    .mul(Mat4.rotationY(Math.toRadians(JANNEY_KNUCKLE_ANGLE_DEG * coverOrKnuckleProgress)))
                    .mul(Mat4.translation(-JANNEY_KNUCKLE_X, 0.0, -JANNEY_KNUCKLE_Z));
            add(out, JANNEY_KNUCKLE, knuckle);
            if (mountedAdapterId != null && mountedAdapterId.contains("rescue")) {
                emitRescueAdapter(out, root.mul(Mat4.translation(JANNEY_CONTACT)), true, adapterKnuckleProgress);
            }
        }
        return out;
    }

    /** Emits static base &amp; covers retained on a coupled running coupler. */
    public static List<ModelPartRef> emitAttachedBaseAndCovers(String couplerModelId, Face facing, float coverProgress) {
        List<ModelPartRef> out = new ArrayList<>(3);
        out.addAll(emitAttachedBase(couplerModelId, facing));
        out.addAll(emitAttachedCovers(couplerModelId, facing, coverProgress));
        return out;
    }

    /** Emits the independent coupler base shifted by {@code -floorOffset} on running carriages (verbatim {@code SnapshotCouplerRenderer}). */
    public static List<ModelPartRef> emitAttachedBase(String couplerModelId, Face facing) {
        Mat4 root = blockFacingTransform(facing);
        String key = couplerModelId == null ? "janney" : couplerModelId.toLowerCase(Locale.ROOT);
        List<ModelPartRef> out = new ArrayList<>(1);
        if (key.contains("crh2_auto") || key.contains("crh2a_auto") || key.contains("tightlock")) {
            add(out, CRH2_AUTO_BASE, root);
        } else if (key.contains("janney") || key.contains("knuckle") || key.contains("universal")) {
            add(out, JANNEY_BASE, root);
        }
        return out;
    }

    /** Emits body-attached coupler covers at unshifted body floor height (verbatim {@code CoveredCouplerRenderer.attached}). */
    public static List<ModelPartRef> emitAttachedCovers(String couplerModelId, Face facing, float coverProgress) {
        Mat4 root = blockFacingTransform(facing);
        String key = couplerModelId == null ? "janney" : couplerModelId.toLowerCase(Locale.ROOT);
        List<ModelPartRef> out = new ArrayList<>(2);
        if (key.contains("crh2_auto") || key.contains("crh2a_auto") || key.contains("tightlock")) {
            add(out, CRH2_AUTO_COVER_LEFT, root.mul(CouplerCoverKinematics.hingedCover(
                    CRH2_COVER_AXIS_X, CRH2_COVER_AXIS_Z, CRH2_COVER_ANGLE_DEG, coverProgress, true)));
            add(out, CRH2_AUTO_COVER_RIGHT, root.mul(CouplerCoverKinematics.hingedCover(
                    CRH2_COVER_AXIS_X, CRH2_COVER_AXIS_Z, CRH2_COVER_ANGLE_DEG, coverProgress, false)));
        }
        return out;
    }

    /** Emits ONLY the static SS7D front coupler hook body (used for fixed world placement while only the knuckle rotates). */
    public static ModelPartRef emitSs7dHeadHookOnly(Face facing, boolean pivotLocalArm) {
        Mat4 base = pivotLocalArm
                ? CouplerCoverKinematics.armAtAxis(SS7D_HEAD_ARM_ORIGIN)
                : blockFacingTransform(facing);
        return new ModelPartRef(SS7D_HEAD_HOOK, "cutout", RenderPose.fromMat4(base), InstanceParams.DEFAULT);
    }

    /** Emits ONLY the moving SS7D front coupler knuckle. */
    public static List<ModelPartRef> emitSs7dHeadKnuckleOnly(Face facing, float knuckleProgress, boolean pivotLocalArm) {
        Mat4 base = pivotLocalArm
                ? CouplerCoverKinematics.armAtAxis(SS7D_HEAD_ARM_ORIGIN)
                : blockFacingTransform(facing);
        Mat4 knuckle = base.mul(Mat4.translation(SS7D_KNUCKLE_X, 0.0, SS7D_KNUCKLE_Z))
                .mul(Mat4.rotationY(Math.toRadians(SS7D_KNUCKLE_ANGLE_DEG * knuckleProgress)))
                .mul(Mat4.translation(-SS7D_KNUCKLE_X, 0.0, -SS7D_KNUCKLE_Z));
        return List.of(new ModelPartRef(SS7D_HEAD_KNUCKLE, "cutout", RenderPose.fromMat4(knuckle), InstanceParams.DEFAULT));
    }

    /** Emits SS7D integrated front Janney coupler hook &amp; knuckle (static world or pivot-local moving arm). */
    public static List<ModelPartRef> emitSs7dHeadCoupler(Face facing, float knuckleProgress, boolean pivotLocalArm) {
        Mat4 base = pivotLocalArm
                ? CouplerCoverKinematics.armAtAxis(SS7D_HEAD_ARM_ORIGIN)
                : blockFacingTransform(facing);
        List<ModelPartRef> out = new ArrayList<>(2);
        add(out, SS7D_HEAD_HOOK, base);
        Mat4 knuckle = base.mul(Mat4.translation(SS7D_KNUCKLE_X, 0.0, SS7D_KNUCKLE_Z))
                .mul(Mat4.rotationY(Math.toRadians(SS7D_KNUCKLE_ANGLE_DEG * knuckleProgress)))
                .mul(Mat4.translation(-SS7D_KNUCKLE_X, 0.0, -SS7D_KNUCKLE_Z));
        add(out, SS7D_HEAD_KNUCKLE, knuckle);
        return out;
    }

    /** Exact arm pivot in block-local NORTH space for any standalone or integrated coupler block. */
    public static Vec armPivotForBlock(String blockPathOrModelId) {
        String key = blockPathOrModelId == null ? "" : blockPathOrModelId.toLowerCase(Locale.ROOT);
        if (key.contains("crh2_auto") || key.contains("crh2a_auto") || key.contains("tightlock")) return CRH2_ARM_ORIGIN;
        if (key.contains("crh2_semiauto") || key.contains("crh2a_endface")) return CRH2_END_ARM_ORIGIN;
        if (key.contains("crh1a_semipermanent") || key.contains("crh1a_endface")) return CRH1_END_ARM_ORIGIN;
        if (key.contains("carriage25g_endface")) return CARRIAGE25_END_ARM_ORIGIN;
        if (key.contains("crh1a_head")) return InterCarriageVisualEmitter.CRH1A_ARM_ORIGIN;
        if (key.contains("ss7d_head")) return SS7D_HEAD_ARM_ORIGIN;
        if (key.contains("scharfenberg")) return new Vec(0.5, 0.6, 0.5);
        return JANNEY_ARM_ORIGIN;
    }

    /** Computes the moving-arm alignment pose {@code -0.5 - origin + movingOffset}. */
    public static RenderPose alignMovingModelPose(Vec origin, Vec movingOffset) {
        double ox = origin != null ? origin.x() : 0.0;
        double oy = origin != null ? origin.y() : 0.0;
        double oz = origin != null ? origin.z() : 0.0;
        double mx = movingOffset != null ? movingOffset.x() : 0.0;
        double my = movingOffset != null ? movingOffset.y() : 0.0;
        double mz = movingOffset != null ? movingOffset.z() : 0.0;
        return RenderPose.translated(-0.5 - ox + mx, -0.5 - oy + my, -0.5 - oz + mz);
    }

    /** Emits a custom moving coupler model when specified, otherwise falling back to built-in coupler arm selection. */
    public static List<ModelPartRef> emitMovingArmWithOverride(
            String couplerModelId, String customMovingModelId, Vec origin, Vec movingOffset,
            float progress, String mountedAdapterId) {
        return emitMovingArmWithOverride(
                couplerModelId, customMovingModelId, origin, movingOffset,
                progress, mountedAdapterId, progress);
    }

    public static List<ModelPartRef> emitMovingArmWithOverride(
            String couplerModelId, String customMovingModelId, Vec origin, Vec movingOffset,
            float progress, String mountedAdapterId, float adapterKnuckleProgress) {
        if (customMovingModelId != null && !customMovingModelId.isBlank()) {
            return List.of(new ModelPartRef(
                    customMovingModelId, "cutout", alignMovingModelPose(origin, movingOffset), InstanceParams.DEFAULT));
        }
        return emitMovingArm(couplerModelId, progress, mountedAdapterId, adapterKnuckleProgress);
    }

    /** Emits a moving coupler arm in pivot-local space for an assembled consist. */
    public static List<ModelPartRef> emitMovingArm(String couplerModelId, float progress, String mountedAdapterId) {
        return emitMovingArm(couplerModelId, progress, mountedAdapterId, progress);
    }

    public static List<ModelPartRef> emitMovingArm(String couplerModelId, float progress,
                                                   String mountedAdapterId, float adapterKnuckleProgress) {
        String key = couplerModelId == null ? "janney" : couplerModelId.toLowerCase(Locale.ROOT);
        List<ModelPartRef> out = new ArrayList<>(6);
        if (key.contains("crh2_auto") || key.contains("crh2a_auto") || key.contains("tightlock")) {
            Mat4 arm = CouplerCoverKinematics.armAtAxis(CRH2_ARM_ORIGIN);
            add(out, CRH2_AUTO_ARM, arm);
            if (mountedAdapterId != null && mountedAdapterId.contains("rescue")) {
                emitRescueAdapter(out, arm.mul(Mat4.translation(CRH2_CONTACT)), false, adapterKnuckleProgress);
            }
        } else if (key.contains("crh2_semiauto") || key.contains("crh2a_endface")) {
            add(out, CRH2_END_COUPLER, CouplerCoverKinematics.armAtAxis(CRH2_END_ARM_ORIGIN));
        } else if (key.contains("crh1a_semipermanent") || key.contains("crh1a_endface")) {
            add(out, CRH1_END_COUPLER, CouplerCoverKinematics.armAtAxis(CRH1_END_ARM_ORIGIN));
        } else if (key.contains("carriage25g_endface")) {
            Mat4 arm = CouplerCoverKinematics.armAtAxis(CARRIAGE25_END_ARM_ORIGIN);
            add(out, CARRIAGE25_END_COUPLER, arm);
            if (mountedAdapterId != null && mountedAdapterId.contains("rescue")) {
                emitRescueAdapter(out, arm.mul(Mat4.translation(CARRIAGE25_CONTACT)), true, adapterKnuckleProgress);
            }
        } else if (key.contains("crh1a_head")) {
            Mat4 arm = CouplerCoverKinematics.armAtAxis(InterCarriageVisualEmitter.CRH1A_ARM_ORIGIN);
            add(out, CRH1_HEAD_COUPLER_REAR, arm);
            add(out, CRH1_HEAD_COUPLER_FRONT,
                    CouplerCoverKinematics.crh1CouplerFrontTransform(InterCarriageVisualEmitter.CRH1A_ARM_ORIGIN, true, progress));
        } else if (key.contains("ss7d_head")) {
            out.addAll(emitSs7dHeadCoupler(Face.NORTH, progress, true));
        } else if (key.contains("scharfenberg")) {
            add(out, SCHARFENBERG_ARM, CouplerCoverKinematics.armAtAxis(new Vec(0.5, 0.6, 0.5)));
        } else {
            Mat4 arm = CouplerCoverKinematics.armAtAxis(JANNEY_ARM_ORIGIN);
            add(out, JANNEY_BODY, arm);
            add(out, JANNEY_BODY_PIN, arm);
            add(out, JANNEY_KNUCKLE_PIN, arm);
            Mat4 knuckle = arm.mul(Mat4.translation(JANNEY_KNUCKLE_X, 0.0, JANNEY_KNUCKLE_Z))
                    .mul(Mat4.rotationY(Math.toRadians(JANNEY_KNUCKLE_ANGLE_DEG * progress)))
                    .mul(Mat4.translation(-JANNEY_KNUCKLE_X, 0.0, -JANNEY_KNUCKLE_Z));
            add(out, JANNEY_KNUCKLE, knuckle);
            if (mountedAdapterId != null && mountedAdapterId.contains("rescue")) {
                emitRescueAdapter(out, arm.mul(Mat4.translation(JANNEY_CONTACT)), true, adapterKnuckleProgress);
            }
        }
        return out;
    }

    /**
     * Emits all mounted coupler adapter layers from {@link CouplerCellData.AdapterRecord} starting at
     * {@code contactPose} in block-local NORTH coordinates, verbatim to {@code CouplerBlockEntityRenderer.renderAdapter}.
     * Interior engaged Janney knuckles remain closed ({@code 0.0f}); only an exposed outermost rescue coupler
     * animates with {@code outerKnuckleProgress}.
     */
    public static List<ModelPartRef> emitAdapterStack(CouplerCellData.AdapterRecord adapter,
                                                      String baseCouplerModelId,
                                                      Mat4 contactPose,
                                                      float outerKnuckleProgress) {
        if (adapter == null || contactPose == null) return List.of();
        String model = CouplerAdapterRules.canonicalizeModelId(baseCouplerModelId);
        if (model.isEmpty()) model = adapter.firstModel();
        boolean stackReversed = !model.equals(adapter.firstModel());
        List<CouplerCellData.AdapterRecord> rawItems = adapter.items();
        int count = rawItems.size();
        List<ModelPartRef> out = new ArrayList<>(count * 2);
        Mat4 cursor = contactPose;
        for (int i = 0; i < count; i++) {
            CouplerCellData.AdapterRecord layer = stackReversed ? rawItems.get(count - 1 - i) : rawItems.get(i);
            boolean layerReversed = !model.equals(layer.firstModel());
            float layerProgress = (i == count - 1 && !layerReversed) ? outerKnuckleProgress : 0.0f;
            if (CouplerAdapterRules.isRescueCouplerAdapter(layer.itemId())) {
                emitRescueAdapter(out, cursor, layerReversed, layerProgress);
            }
            Point3 off = layer.offsetFrom(model);
            cursor = cursor.mul(Mat4.translation(off.x(), off.y(), off.z()));
            String nextModel = layer.otherModel(model);
            if (nextModel == null) break;
            model = nextModel;
        }
        return out;
    }

    private static void emitRescueAdapter(List<ModelPartRef> out, Mat4 mountPose, boolean reversed, float knuckleProgress) {
        Mat4 base = mountPose;
        if (reversed) {
            base = base.mul(Mat4.rotationY(Math.PI))
                    .mul(Mat4.translation(-RESCUE_CONTACT.x(), -RESCUE_CONTACT.y(), -RESCUE_CONTACT.z()));
        }
        // Verbatim to CouplerBlockEntityRenderer.java:86 & RescueCouplerState.exposed:
        // when reversed onto a Janney host, the adapter's knuckle end is engaged and stays closed (0f).
        float effectiveKnuckle = reversed ? 0.0f : knuckleProgress;
        add(out, RESCUE_BODY, base);
        Mat4 knuckle = base.mul(Mat4.translation(RESCUE_KNUCKLE_X, 0.0, RESCUE_KNUCKLE_Z))
                .mul(Mat4.rotationY(Math.toRadians(RESCUE_KNUCKLE_ANGLE_DEG * effectiveKnuckle)))
                .mul(Mat4.translation(-RESCUE_KNUCKLE_X, 0.0, -RESCUE_KNUCKLE_Z));
        add(out, RESCUE_KNUCKLE, knuckle);
    }

    private static Mat4 blockFacingTransform(Face facing) {
        double yaw = switch (facing) {
            case EAST -> -90.0;
            case SOUTH -> 180.0;
            case WEST -> 90.0;
            default -> 0.0;
        };
        return Mat4.translation(0.5, 0.5, 0.5)
                .mul(Mat4.rotationY(Math.toRadians(yaw)))
                .mul(Mat4.translation(-0.5, -0.5, -0.5));
    }

    private static void add(List<ModelPartRef> out, String geometryId, Mat4 transform) {
        out.add(new ModelPartRef(geometryId, "cutout", RenderPose.fromMat4(transform), InstanceParams.DEFAULT));
    }
}
