package willow.train.hexie.animation.part;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;

/**
 * Pure-Java Z4 carriage-door and OBJ end-face door emitter reproducing verbatim:
 * <ul>
 *   <li>{@code CRH1DoorRenderer} (2-stage outward + lateral plug door with cutout body &amp; translucent glass);</li>
 *   <li>{@code CarriageDoorParts} + {@code CRH2DoorModelSelection} (CRH2A passenger, wide passenger, cab hinged doors);</li>
 *   <li>Legacy two-part sliding/hinged doors ({@code CustomRenderedDoorBlock});</li>
 *   <li>{@code OBJRenderableEndFaceRenderer} (2-leaf sliding or hinged end-face doors).</li>
 * </ul>
 */
public final class DoorRenderEmitter {
    public static final String CRH2_PASSENGER_DOOR_FRAME = "hexie:block/crh2a/doors/crh2a_passenger_door_frame";
    public static final String CRH2_PASSENGER_DOOR_FRAME_LEFT = "hexie:block/crh2a/doors/crh2a_psg_door_frame_left";
    public static final String CRH2_PASSENGER_DOOR_FRAME_RIGHT = "hexie:block/crh2a/doors/crh2a_psg_door_frame_right";
    public static final String CRH2_PASSENGER_DOOR_LEFT_BODY = "hexie:block/crh2a/doors/crh2a_passenger_door_left_body";
    public static final String CRH2_PASSENGER_DOOR_RIGHT_BODY = "hexie:block/crh2a/doors/crh2a_passenger_door_right_body";
    public static final String CRH2_PASSENGER_DOOR_LEFT_GLASS = "hexie:block/crh2a/doors/crh2a_passenger_door_left_glass";
    public static final String CRH2_PASSENGER_DOOR_RIGHT_GLASS = "hexie:block/crh2a/doors/crh2a_passenger_door_right_glass";
    public static final String CRH2_WIDE_PASSENGER_DOOR_LEFT_BODY = "hexie:block/crh2a/doors/crh2a_passenger_door_wide_left_body";
    public static final String CRH2_WIDE_PASSENGER_DOOR_RIGHT_BODY = "hexie:block/crh2a/doors/crh2a_passenger_door_wide_right_body";
    public static final String CRH2_WIDE_PASSENGER_DOOR_LEFT_GLASS = "hexie:block/crh2a/doors/crh2a_passenger_door_wide_left_glass";
    public static final String CRH2_WIDE_PASSENGER_DOOR_RIGHT_GLASS = "hexie:block/crh2a/doors/crh2a_passenger_door_wide_right_glass";
    public static final String CRH2_WIDE_PASSENGER_DOOR_FRAME_LEFT = "hexie:block/crh2a/doors/crh2a_passenger_door_wide_frame_left";
    public static final String CRH2_WIDE_PASSENGER_DOOR_FRAME_RIGHT = "hexie:block/crh2a/doors/crh2a_passenger_door_wide_frame_right";
    public static final String CRH2_CAB_DOOR_LEFT_BODY = "hexie:block/crh2a/doors/crh2a_cab_door_left_body";
    public static final String CRH2_CAB_DOOR_RIGHT_BODY = "hexie:block/crh2a/doors/crh2a_cab_door_right_body";
    public static final String CRH2_CAB_DOOR_LEFT_GLASS = "hexie:block/crh2a/doors/crh2a_cab_door_left_glass";
    public static final String CRH2_CAB_DOOR_RIGHT_GLASS = "hexie:block/crh2a/doors/crh2a_cab_door_right_glass";

    private static final List<String> ALL_REQUIRED_MODELS;
    static {
        Set<String> all = new LinkedHashSet<>();
        all.add(CRH2_PASSENGER_DOOR_FRAME);
        all.add(CRH2_PASSENGER_DOOR_FRAME_LEFT);
        all.add(CRH2_PASSENGER_DOOR_FRAME_RIGHT);
        all.add(CRH2_PASSENGER_DOOR_LEFT_BODY);
        all.add(CRH2_PASSENGER_DOOR_RIGHT_BODY);
        all.add(CRH2_PASSENGER_DOOR_LEFT_GLASS);
        all.add(CRH2_PASSENGER_DOOR_RIGHT_GLASS);
        all.add(CRH2_WIDE_PASSENGER_DOOR_LEFT_BODY);
        all.add(CRH2_WIDE_PASSENGER_DOOR_RIGHT_BODY);
        all.add(CRH2_WIDE_PASSENGER_DOOR_LEFT_GLASS);
        all.add(CRH2_WIDE_PASSENGER_DOOR_RIGHT_GLASS);
        all.add(CRH2_WIDE_PASSENGER_DOOR_FRAME_LEFT);
        all.add(CRH2_WIDE_PASSENGER_DOOR_FRAME_RIGHT);
        all.add(CRH2_CAB_DOOR_LEFT_BODY);
        all.add(CRH2_CAB_DOOR_RIGHT_BODY);
        all.add(CRH2_CAB_DOOR_LEFT_GLASS);
        all.add(CRH2_CAB_DOOR_RIGHT_GLASS);
        for (String side : new String[]{"_left", "_right"}) {
            for (String part : new String[]{"_frame", ""}) {
                for (String layer : new String[]{"_body", "_glass"}) {
                    all.add("hexie:block/crh1a/doors/crh1a_psg_door" + part + side + layer);
                }
            }
        }
        ALL_REQUIRED_MODELS = List.copyOf(all);
    }

    private DoorRenderEmitter() {}

    public static List<String> allRequiredModelPaths() {
        return ALL_REQUIRED_MODELS;
    }

    /** Verbatim pure-Java port of {@code CRH1DoorRenderer.drawParts}. */
    public static List<ModelPartRef> emitCrh1aDoor(Face facing, boolean rightHinge, float progress) {
        List<ModelPartRef> out = new ArrayList<>(4);
        out.addAll(emitCrh1aDoorFrame(facing, rightHinge));
        out.addAll(emitCrh1aDoorLeaf(facing, rightHinge, progress));
        return out;
    }

    /** Static CRH1A door frame layers (body + glass) suitable for rigid carriage/world batching. */
    public static List<ModelPartRef> emitCrh1aDoorFrame(Face facing, boolean rightHinge) {
        String side = rightHinge ? "_right" : "_left";
        RenderPose basePose = RenderPose.fromMat4(blockCenterFacingYaw(facing));
        return List.of(
                new ModelPartRef("hexie:block/crh1a/doors/crh1a_psg_door_frame" + side + "_body",
                        "cutout", basePose, InstanceParams.DEFAULT),
                new ModelPartRef("hexie:block/crh1a/doors/crh1a_psg_door_frame" + side + "_glass",
                        "translucent", basePose, InstanceParams.DEFAULT)
        );
    }

    /** Animated CRH1A door leaf layers (body + glass) driven solely by {@code progress}. */
    public static List<ModelPartRef> emitCrh1aDoorLeaf(Face facing, boolean rightHinge, float progress) {
        String side = rightHinge ? "_right" : "_left";
        Mat4 base = blockCenterFacingYaw(facing);
        Vec offset = DoorKinematics.crh1Offset(progress, rightHinge);
        RenderPose leafPose = RenderPose.fromMat4(base.mul(Mat4.translation(offset)));
        return List.of(
                new ModelPartRef("hexie:block/crh1a/doors/crh1a_psg_door" + side + "_body",
                        "cutout", leafPose, InstanceParams.DEFAULT),
                new ModelPartRef("hexie:block/crh1a/doors/crh1a_psg_door" + side + "_glass",
                        "translucent", leafPose, InstanceParams.DEFAULT)
        );
    }

    /** Verbatim pure-Java port of CRH2 branch in {@code CarriageDoorParts.drawParts}. */
    public static List<ModelPartRef> emitCrh2aDoor(DoorKinematics.Crh2DoorType type, Face facing,
                                                   boolean leftSide, boolean hasPassengerFrame,
                                                   boolean reverseSlide, float progress) {
        List<ModelPartRef> out = new ArrayList<>(3);
        out.addAll(emitCrh2aDoorFrame(type, facing, leftSide, hasPassengerFrame));
        out.addAll(emitCrh2aDoorLeaf(type, facing, leftSide, reverseSlide, progress));
        return out;
    }

    /** Static CRH2A passenger/wide door frame (empty for cab door) suitable for rigid batching. */
    public static List<ModelPartRef> emitCrh2aDoorFrame(DoorKinematics.Crh2DoorType type, Face facing,
                                                        boolean leftSide, boolean hasPassengerFrame) {
        if (type == DoorKinematics.Crh2DoorType.CAB) {
            return List.of();
        }
        boolean mirrored = !leftSide;
        RenderPose basePose = RenderPose.fromMat4(blockCenterFacingYaw(facing));
        String frameModel = crh2PassengerDoorFrame(type, hasPassengerFrame, mirrored);
        return List.of(new ModelPartRef(frameModel, "cutout", basePose, InstanceParams.DEFAULT));
    }

    /** Animated CRH2A door leaf layers (body + glass) driven solely by {@code progress}. */
    public static List<ModelPartRef> emitCrh2aDoorLeaf(DoorKinematics.Crh2DoorType type, Face facing,
                                                       boolean leftSide, boolean reverseSlide, float progress) {
        boolean mirrored = !leftSide;
        Mat4 base = blockCenterFacingYaw(facing);
        RenderPose leafPose = RenderPose.fromMat4(
                base.mul(DoorKinematics.crh2LeafTransform(type, mirrored, reverseSlide, progress)));
        return List.of(
                new ModelPartRef(crh2DoorLayer(type, mirrored, false), "cutout", leafPose, InstanceParams.DEFAULT),
                new ModelPartRef(crh2DoorLayer(type, mirrored, true), "translucent", leafPose, InstanceParams.DEFAULT)
        );
    }

    /** Shared rigid-leaf pose for a legacy two-part sliding/hinged door (lower at IDENTITY, upper at +1Y). */
    public static RenderPose legacyTwoPartDoorPose(Face facing, boolean leftSide, boolean slideDoor, float progress) {
        double yawDeg = -oppositeYRot(facing) - 180.0;
        Mat4 base = Mat4.translation(0.5, 0.0, 0.5)
                .mul(Mat4.rotationY(Math.toRadians(yawDeg)))
                .mul(Mat4.translation(leftSide ? 0.5 : -0.5, 0.0, -0.5))
                .mul(DoorKinematics.legacyTwoPartDoorTransform(slideDoor, leftSide, progress));
        return RenderPose.fromMat4(base);
    }

    /** Verbatim pure-Java port of legacy two-part door branch in {@code CarriageDoorParts.drawParts}. */
    public static List<ModelPartRef> emitLegacyTwoPartDoor(Face facing, boolean leftSide, boolean slideDoor,
                                                           float progress, String lowerModelId, String upperModelId) {
        double yawDeg = -oppositeYRot(facing) - 180.0;
        Mat4 base = Mat4.translation(0.5, 0.0, 0.5)
                .mul(Mat4.rotationY(Math.toRadians(yawDeg)))
                .mul(Mat4.translation(leftSide ? 0.5 : -0.5, 0.0, -0.5))
                .mul(DoorKinematics.legacyTwoPartDoorTransform(slideDoor, leftSide, progress));
        Mat4 upper = base.mul(Mat4.translation(0.0, 1.0, 0.0));
        List<ModelPartRef> out = new ArrayList<>(2);
        if (lowerModelId != null && !lowerModelId.isBlank()) {
            out.add(new ModelPartRef(lowerModelId, "cutout", RenderPose.fromMat4(base), InstanceParams.DEFAULT));
        }
        if (upperModelId != null && !upperModelId.isBlank()) {
            out.add(new ModelPartRef(upperModelId, "cutout", RenderPose.fromMat4(upper), InstanceParams.DEFAULT));
        }
        return out;
    }

    /** Verbatim pure-Java port of {@code OBJRenderableEndFaceRenderer.drawParts}. */
    public static List<ModelPartRef> emitObjEndFaceDoors(Face facing, boolean hinged, float progress,
                                                         String leftModelId, String rightModelId) {
        double yawDeg = -oppositeYRot(facing) - 90.0;
        Mat4 root = Mat4.translation(0.5, -1.0, 0.5).mul(Mat4.rotationY(Math.toRadians(yawDeg)));
        List<ModelPartRef> out = new ArrayList<>(2);
        if (leftModelId != null && !leftModelId.isBlank()) {
            out.add(new ModelPartRef(leftModelId, "cutout",
                    RenderPose.fromMat4(root.mul(objLeafTransform(hinged, progress, true))), InstanceParams.DEFAULT));
        }
        if (rightModelId != null && !rightModelId.isBlank()) {
            out.add(new ModelPartRef(rightModelId, "cutout",
                    RenderPose.fromMat4(root.mul(objLeafTransform(hinged, progress, false))), InstanceParams.DEFAULT));
        }
        return out;
    }

    private static Mat4 objLeafTransform(boolean hinged, float progress, boolean left) {
        int side = left ? 1 : -1;
        Mat4 m = Mat4.translation(-0.6, 0.0, side * 0.375);
        if (hinged) {
            return m.mul(Mat4.rotationY(Math.toRadians(side * progress * 90.0)));
        } else if (progress < 0.4f) {
            return m.mul(Mat4.translation(0.2 * (progress / 0.4), 0.0, 0.0));
        } else {
            return m.mul(Mat4.translation(0.2, 0.0, side * 0.4 * ((progress - 0.4) / 0.6)));
        }
    }

    /** Verbatim port of {@code CRH2DoorModelSelection.crh2PassengerDoorFrame}. */
    public static String crh2PassengerDoorFrame(DoorKinematics.Crh2DoorType type, boolean framed, boolean mirrored) {
        if (type == DoorKinematics.Crh2DoorType.WIDE_PASSENGER) {
            return mirrored ? CRH2_WIDE_PASSENGER_DOOR_FRAME_RIGHT : CRH2_WIDE_PASSENGER_DOOR_FRAME_LEFT;
        }
        if (!framed) return CRH2_PASSENGER_DOOR_FRAME;
        return mirrored ? CRH2_PASSENGER_DOOR_FRAME_RIGHT : CRH2_PASSENGER_DOOR_FRAME_LEFT;
    }

    /** Verbatim port of {@code CRH2DoorModelSelection.crh2DoorLayer}. */
    public static String crh2DoorLayer(DoorKinematics.Crh2DoorType type, boolean mirrored, boolean glass) {
        if (type == DoorKinematics.Crh2DoorType.WIDE_PASSENGER) {
            if (glass) return mirrored ? CRH2_WIDE_PASSENGER_DOOR_RIGHT_GLASS : CRH2_WIDE_PASSENGER_DOOR_LEFT_GLASS;
            return mirrored ? CRH2_WIDE_PASSENGER_DOOR_RIGHT_BODY : CRH2_WIDE_PASSENGER_DOOR_LEFT_BODY;
        }
        if (type == DoorKinematics.Crh2DoorType.PASSENGER) {
            if (glass) return mirrored ? CRH2_PASSENGER_DOOR_RIGHT_GLASS : CRH2_PASSENGER_DOOR_LEFT_GLASS;
            return mirrored ? CRH2_PASSENGER_DOOR_RIGHT_BODY : CRH2_PASSENGER_DOOR_LEFT_BODY;
        }
        if (glass) return mirrored ? CRH2_CAB_DOOR_RIGHT_GLASS : CRH2_CAB_DOOR_LEFT_GLASS;
        return mirrored ? CRH2_CAB_DOOR_RIGHT_BODY : CRH2_CAB_DOOR_LEFT_BODY;
    }

    private static Mat4 blockCenterFacingYaw(Face facing) {
        double deg = switch (facing) {
            case EAST -> -90.0;
            case SOUTH -> 180.0;
            case WEST -> 90.0;
            default -> 0.0;
        };
        return Mat4.translation(0.5, 0.0, 0.5)
                .mul(Mat4.rotationY(Math.toRadians(deg)))
                .mul(Mat4.translation(-0.5, 0.0, -0.5));
    }

    private static double oppositeYRot(Face facing) {
        return switch (facing) {
            case NORTH -> 0.0;    // opposite is SOUTH -> toYRot() = 0
            case EAST -> 90.0;    // opposite is WEST  -> toYRot() = 90
            case SOUTH -> 180.0;  // opposite is NORTH -> toYRot() = 180
            case WEST -> 270.0;   // opposite is EAST  -> toYRot() = -90 / 270
            default -> 0.0;
        };
    }
}
