package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.coupler.BellowsDeformation;
import willow.train.hexie.animation.coupler.CouplerCoverKinematics;
import willow.train.hexie.animation.coupler.CouplerRenderEmitter;
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
import willow.train.hexie.animation.coupler.InterCarriageVisualEmitter;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.animation.graph.CarriageRenderEmitter;
import willow.train.hexie.animation.part.DoorKinematics;
import willow.train.hexie.animation.part.DoorRenderEmitter;
import willow.train.hexie.animation.part.LinearChaser;
import willow.train.hexie.animation.part.WiperAndPartKinematics;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.DoorCellData;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.SignageAttachmentPayload;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.space.payload.StationDeviceCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.carbody.PartCellLayoutCatalog;
import willow.train.hexie.consist.hunting.HuntingFrame;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.PartTriangleSource;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.signage.HeadPlateSurfaceEmitter;
import willow.train.hexie.signage.PanelAttachmentPicker;
import willow.train.hexie.signage.PanelDisplayLayout;
import willow.train.hexie.signage.PanelMarkingProfile;
import willow.train.hexie.signage.SignDataModels.PassengerDisplayInfo;
import willow.train.hexie.signage.SignTypography;
import willow.train.hexie.signage.SignagePanelEnums.PanelDisplayColumnKind;
import willow.train.hexie.signage.SignagePanelEnums.SlabTypes;
import willow.train.hexie.signage.SignageSurfaceEmitter;
import willow.train.hexie.station.sign.GroundStationSignService;
import willow.train.hexie.traincontrol.cab.CabDisplayState;
import willow.train.hexie.traincontrol.cab.CabDmiClientState;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.cab.DmiState;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2DmiSurface;

/**
 * Pure-Java Z7 dynamic sub-group emitter for live running carriages (card {@code Z7-C04}).
 *
 * <p>Consumes Z0 strong-typed {@link BlockStateData} + {@code Optional<CellPayload>} and typed
 * {@link CarriageAttachmentsMsg.AttachmentEntry} ({@link StickerAttachmentPayload} /
 * {@link SignageAttachmentPayload}) exclusively — ZERO Minecraft, NeoForge, JOML, LWJGL, renderer,
 * or SNBT dependencies.
 *
 * <p>Enforces every verified audit fix verbatim:
 * <ul>
 *   <li><b>{@code D3-05}</b>: {@code model_workbench} door chasers advance ONLY inside
 *       {@link #tickCarriageAnimations} at 20 Hz using recursive {@link #maxDoorDurationTicks} and
 *       are sampled read-only with {@code partialTick} during {@link #emitCarriageDynamics}.</li>
 *   <li><b>{@code D3-02}</b>: {@code resolveCoupledPartner} reads BOTH own and partner poses strictly
 *       from {@code interpolatedAllPoses} via {@link BellowsDeformation.PartnerMount#between}.</li>
 *   <li><b>{@code D3-15}</b>: Electronic PIS scroll bucketing uses {@link SignTypography#requiresScroll}
 *       (covering {@code origin—destination}, standalone {@code destination}, and standalone {@code nextStop}).</li>
 *   <li><b>{@code D3-07}</b>: Curved CRH1A/CRH2A vehicle marking panels emit full
 *       {@link PanelMarkingProfile} vertical depth profiles (optionally refined via {@link PartTriangleSource}).</li>
 *   <li><b>Head plates</b>: Emits CRH2A, SS7D, and 25G DC600V plates via {@link HeadPlateSurfaceEmitter}
 *       and intentionally emits ZERO CR200J head plates.</li>
 * </ul>
 */
public final class CarriageDynamicVisualEmitter {
    public static final float COUPLER_STEP = 0.10f;
    public static final double DMI_CULL_RANGE_METERS = 28.0;
    public static final double DMI_CULL_RANGE_SQ = DMI_CULL_RANGE_METERS * DMI_CULL_RANGE_METERS;
    public static final double PIS_SCROLL_CULL_METERS = 48.0;
    public static final double PIS_SCROLL_CULL_SQ = PIS_SCROLL_CULL_METERS * PIS_SCROLL_CULL_METERS;
    public static final int DEFAULT_WORKBENCH_DOOR_DURATION_TICKS = 20;

    private static final double PARTNER_MAX_CARRIAGE_DIST = 42.0;
    private static final double PARTNER_MAX_COUPLER_DIST_SQ = 10.0 * 10.0;
    private static final double MOUNTED_DISPLAY_PROUD_BIAS = 0.0015;

    // Exact authored contact points matching CouplerRenderEmitter for multi-layer adapter stacks
    private static final Vec CRH2_AUTO_CONTACT = new Vec(0.5, 0.7625, -0.2140625);
    private static final Vec JANNEY_CONTACT = new Vec(0.5, 0.6051, 0.5);

    // Authored OBJ end-face door models (Cr200jPackRegistries)
    public static final String OBJ_CR200J_DOOR_LEFT =
            "hexie:block/carriage/carriage_marshalled_cr200j/end_face/end_face_door_lh";
    public static final String OBJ_CR200J_DOOR_RIGHT =
            "hexie:block/carriage/carriage_marshalled_cr200j/end_face/end_face_door";

    /** Sub-part geometry suffixes for unshifted standalone bogey bolster &amp; separate EMU floor meshes. */
    public static final String BOGEY_BOLSTER_SUFFIX = "#bogey_bolster";
    public static final String BOGEY_FLOOR_SUFFIX = "#bogey_floor";

    // ==================== Pure-Java SPIs ====================

    /** Pure-Java world rain sensor sampled at SS7D windshield world position every 20 ticks. */
    @FunctionalInterface
    public interface RainProbe {
        RainProbe NEVER = worldPos -> false;

        boolean isRainingAt(Vec worldPos);
    }

    /** Pure-Java cab driving-console handle state lookup (live client overrides or persisted cell payload). */
    @FunctionalInterface
    public interface HandleLookup {
        HandleLookup NEUTRAL = (trainId, carriageId, cell, state) -> handleStateFromCellData(state);

        HandleState forConsole(UUID trainId, UUID carriageId, Cell cell, BlockStateData state);

        /** Train-level handle lookup used for stationary headlight direction fallback (reverser). */
        default HandleState forTrain(UUID trainId) {
            return HandleState.NEUTRAL;
        }
    }

    /** Pure-Java client asset availability bridge for FreePaint, ModelWorkbench, and Decal textures/meshes. */
    public interface AssetAvailability {
        AssetAvailability EMPTY = new AssetAvailability() {
            @Override public boolean hasTexture(String hash) { return false; }
            @Override public WorkbenchMeshData meshForHash(String hash) { return null; }
            @Override public long assetGeneration() { return 0L; }
            @Override public DynamicTextureSpec textureSpec(String textureId, String hash) { return null; }
        };

        boolean hasTexture(String hash);

        WorkbenchMeshData meshForHash(String hash);

        long assetGeneration();

        /**
         * Returns the Channel B {@link DynamicTextureSpec} for {@code (textureId, hash)}, or {@code null}
         * if the texture is not yet loaded. Implementations may inspect {@code textureId} prefixes
         * ({@code "paint:sm_"} / {@code "paint:sm_tr_"}) to emit specular-alpha normalized specs via
         * {@link CustomSceneEmitter#buildWorkbenchSmoothTextureSpec}.
         */
        DynamicTextureSpec textureSpec(String textureId, String hash);

        /** Built-in default FreePaint 25G panel, 9 roof-slot, &amp; 6 omni-face textures to enqueue on demand. */
        default Map<String, DynamicTextureSpec> builtinDefaultTextures() {
            return Map.of();
        }

        /**
         * Returns {@code true} if the renderer already holds (or just restored from persistent disk cache)
         * the exact canonical compiled mesh for {@code (geometryId, revision)}, allowing {@code :core}
         * to skip rebuilding {@link ProceduralMeshSpec} triangles completely.
         */
        default boolean hasCompiledGeometry(String geometryId, long revision) {
            return false;
        }
    }

    /**
     * Exact slope-aligned mounted electronic display layout in cell-local coordinates
     * (pure-Java projection of {@code PassengerPanelModels.Layout}).
     */
    public record MountedDisplayLayout(
            Vec signOrigin,
            Vec numberOrigin,
            Vec right,
            Vec up,
            Vec normal
    ) {
        public MountedDisplayLayout {
            Objects.requireNonNull(right, "right");
            Objects.requireNonNull(up, "up");
            Objects.requireNonNull(normal, "normal");
        }

        public RenderPose poseAt(Cell cell, Vec localOrigin) {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(localOrigin, "localOrigin");
            double px = cell.x() + localOrigin.x() + normal.x() * MOUNTED_DISPLAY_PROUD_BIAS;
            double py = cell.y() + localOrigin.y() + normal.y() * MOUNTED_DISPLAY_PROUD_BIAS;
            double pz = cell.z() + localOrigin.z() + normal.z() * MOUNTED_DISPLAY_PROUD_BIAS;
            return RenderPose.fromMat4(Mat4.fromAffineRows(
                    right.x(), up.x(), normal.x(), px,
                    right.y(), up.y(), normal.y(), py,
                    right.z(), up.z(), normal.z(), pz));
        }
    }

    /** Optional pure-Java lookup for exact recessed/sloped mounted electronic display coordinates on carriage panels. */
    @FunctionalInterface
    public interface MountedDisplayLayoutLookup {
        MountedDisplayLayoutLookup EMPTY = state -> Optional.empty();

        Optional<MountedDisplayLayout> layoutFor(BlockStateData state);
    }

    /**
     * Immutable per-carriage frame context consumed by {@link #emitCarriageDynamics}.
     * {@code bodyPose} and every entry in {@code interpolatedAllPoses} MUST be sub-tick interpolated
     * by the caller ({@code ConsistVisualOrchestrator}) so inter-carriage bellows, cables, and coupler
     * arms stay jitter-free ({@code D3-02}).
     */
    public record CarriageEmitContext(
            UUID trainId,
            UUID carriageId,
            long bodyGroupId,
            RenderPose bodyPose,
            Vec worldVelocity,
            Map<Cell, BlockStateData> cells,
            List<CarriageAttachmentsMsg.AttachmentEntry> attachments,
            double speedMps,
            TrainComposition composition,
            Map<UUID, RenderPose> interpolatedAllPoses,
            Map<UUID, RenderPose> baseAllPoses,
            Function<UUID, Map<Cell, BlockStateData>> partnerCellsLookup,
            long gameTimeTicks,
            float partialTick,
            Vec cameraPosition,
            PartTriangleSource triangleSource,
            HandleLookup handleLookup,
            AssetAvailability assets,
            MountedDisplayLayoutLookup displayLayouts,
            Function<UUID, Optional<CabDmiClientState.Entry>> dmiLookup,
            HuntingFrame huntingFrame
    ) {
        public CarriageEmitContext {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(carriageId, "carriageId");
            bodyPose = bodyPose != null ? bodyPose : RenderPose.IDENTITY;
            cells = cells != null ? cells : Map.of();
            attachments = attachments != null ? attachments : List.of();
            speedMps = Double.isFinite(speedMps) ? speedMps : 0.0;
            interpolatedAllPoses = interpolatedAllPoses != null ? interpolatedAllPoses : Map.of();
            baseAllPoses = (baseAllPoses != null && !baseAllPoses.isEmpty()) ? baseAllPoses : interpolatedAllPoses;
            partnerCellsLookup = partnerCellsLookup != null ? partnerCellsLookup : id -> null;
            partialTick = (float) MathClamp.clamp(Float.isFinite(partialTick) ? partialTick : 0.0f, 0.0, 1.0);
            triangleSource = triangleSource != null ? triangleSource : PartTriangleSource.EMPTY;
            handleLookup = handleLookup != null ? handleLookup : HandleLookup.NEUTRAL;
            assets = assets != null ? assets : AssetAvailability.EMPTY;
            displayLayouts = displayLayouts != null ? displayLayouts : MountedDisplayLayoutLookup.EMPTY;
            dmiLookup = dmiLookup != null ? dmiLookup : CabDmiClientState::forTrain;
            huntingFrame = huntingFrame != null ? huntingFrame : HuntingFrame.ZERO;
        }

        /** Backward-compatible constructor defaulting {@code baseAllPoses} to {@code interpolatedAllPoses}. */
        public CarriageEmitContext(
                UUID trainId,
                UUID carriageId,
                long bodyGroupId,
                RenderPose bodyPose,
                Vec worldVelocity,
                Map<Cell, BlockStateData> cells,
                List<CarriageAttachmentsMsg.AttachmentEntry> attachments,
                double speedMps,
                TrainComposition composition,
                Map<UUID, RenderPose> interpolatedAllPoses,
                Function<UUID, Map<Cell, BlockStateData>> partnerCellsLookup,
                long gameTimeTicks,
                float partialTick,
                Vec cameraPosition,
                PartTriangleSource triangleSource,
                HandleLookup handleLookup,
                AssetAvailability assets,
                MountedDisplayLayoutLookup displayLayouts,
                Function<UUID, Optional<CabDmiClientState.Entry>> dmiLookup,
                HuntingFrame huntingFrame) {
            this(trainId, carriageId, bodyGroupId, bodyPose, worldVelocity, cells, attachments,
                    speedMps, composition, interpolatedAllPoses, interpolatedAllPoses, partnerCellsLookup,
                    gameTimeTicks, partialTick, cameraPosition, triangleSource,
                    handleLookup, assets, displayLayouts, dmiLookup, huntingFrame);
        }

        /** Convenience constructor defaulting {@code huntingFrame} to {@link HuntingFrame#ZERO}. */
        public CarriageEmitContext(
                UUID trainId,
                UUID carriageId,
                long bodyGroupId,
                RenderPose bodyPose,
                Vec worldVelocity,
                Map<Cell, BlockStateData> cells,
                List<CarriageAttachmentsMsg.AttachmentEntry> attachments,
                double speedMps,
                TrainComposition composition,
                Map<UUID, RenderPose> interpolatedAllPoses,
                Function<UUID, Map<Cell, BlockStateData>> partnerCellsLookup,
                long gameTimeTicks,
                float partialTick,
                Vec cameraPosition,
                PartTriangleSource triangleSource,
                HandleLookup handleLookup,
                AssetAvailability assets,
                MountedDisplayLayoutLookup displayLayouts,
                Function<UUID, Optional<CabDmiClientState.Entry>> dmiLookup) {
            this(trainId, carriageId, bodyGroupId, bodyPose, worldVelocity, cells, attachments,
                    speedMps, composition, interpolatedAllPoses, interpolatedAllPoses, partnerCellsLookup,
                    gameTimeTicks, partialTick, cameraPosition, triangleSource,
                    handleLookup, assets, displayLayouts, dmiLookup, HuntingFrame.ZERO);
        }

        /** Convenience constructor using the global {@link CabDmiClientState#forTrain} receiver cache. */
        public CarriageEmitContext(
                UUID trainId,
                UUID carriageId,
                long bodyGroupId,
                RenderPose bodyPose,
                Vec worldVelocity,
                Map<Cell, BlockStateData> cells,
                List<CarriageAttachmentsMsg.AttachmentEntry> attachments,
                double speedMps,
                TrainComposition composition,
                Map<UUID, RenderPose> interpolatedAllPoses,
                Function<UUID, Map<Cell, BlockStateData>> partnerCellsLookup,
                long gameTimeTicks,
                float partialTick,
                Vec cameraPosition,
                PartTriangleSource triangleSource,
                HandleLookup handleLookup,
                AssetAvailability assets,
                MountedDisplayLayoutLookup displayLayouts) {
            this(trainId, carriageId, bodyGroupId, bodyPose, worldVelocity, cells, attachments,
                    speedMps, composition, interpolatedAllPoses, partnerCellsLookup,
                    gameTimeTicks, partialTick, cameraPosition, triangleSource,
                    handleLookup, assets, displayLayouts, CabDmiClientState::forTrain, HuntingFrame.ZERO);
        }
    }

    /** Applies a {@link HuntingFrame} body offset/yaw/pitch/roll onto a carriage's base rail {@link RenderPose}. */
    public static RenderPose applyHuntingToBodyPose(RenderPose basePose, HuntingFrame hunting) {
        if (basePose == null) return RenderPose.IDENTITY;
        if (hunting == null || hunting.body().isZero()) return basePose;
        HuntingFrame.Pose hb = hunting.body();
        Quat baseRot = basePose.rotation().normalize();
        Vec shift = baseRot.rotate(new Vec(hb.offset().x(), hb.offset().y(), hb.offset().z()));
        Quat huntingRot = Quat.fromEulerYXZ(hb.yaw(), hb.pitch(), hb.roll());
        return RenderPose.rigid(basePose.translation().add(shift), baseRot.mul(huntingRot).normalize());
    }

    /**
     * Expresses a rail-centered bogey's support pose (plus its own lateral/yaw hunting wave) in the
     * carriage's hunting-presented body frame, cancelling body sway so the bogey stays on the rails
     * while suspension links articulate across the relative motion.
     */
    public static RenderPose applyHuntingToBogeyPose(RenderPose baseSupportInBody, HuntingFrame hunting, int bogeyIndex) {
        if (baseSupportInBody == null) return RenderPose.IDENTITY;
        if (hunting == null || hunting.isZero()) return baseSupportInBody;
        HuntingFrame.Pose hb = hunting.body();
        HuntingFrame.Bogey wave = hunting.bogey(bogeyIndex);
        if (hb.isZero() && wave.isZero()) return baseSupportInBody;

        Vec posInBase = baseSupportInBody.translation();
        Quat rotInBase = baseSupportInBody.rotation().normalize();
        if (wave.lateral() != 0.0) {
            posInBase = posInBase.add(rotInBase.rotate(new Vec(wave.lateral(), 0.0, 0.0)));
        }
        if (wave.yaw() != 0.0) {
            rotInBase = rotInBase.mul(Quat.rotationY(wave.yaw())).normalize();
        }
        if (hb.isZero()) {
            return RenderPose.rigid(posInBase, rotInBase);
        }
        Quat bodyHuntingInv = Quat.fromEulerYXZ(hb.yaw(), hb.pitch(), hb.roll()).conjugate();
        Vec hbOffset = new Vec(hb.offset().x(), hb.offset().y(), hb.offset().z());
        Vec posInPresented = bodyHuntingInv.rotate(posInBase.subtract(hbOffset));
        Quat rotInPresented = bodyHuntingInv.mul(rotInBase).normalize();
        return RenderPose.rigid(posInPresented, rotInPresented);
    }

    // ==================== Pure-Java Built-In Block Catalogs ====================

    private record LegacyDoorSpec(
            String leftBottom,
            String leftTop,
            String rightBottom,
            String rightTop,
            boolean slideDoor
    ) {}

    private static final Map<String, LegacyDoorSpec> LEGACY_CUSTOM_DOORS = Map.of(
            "original_25k_sliding_door", new LegacyDoorSpec(
                    "hexie:block/door/sliding_door_25k_bottom",
                    "hexie:block/door/sliding_door_25k_upper",
                    "hexie:block/door/sliding_door_25k_bottom_lh",
                    "hexie:block/door/sliding_door_25k_upper_lh",
                    true),
            "original_25t_sliding_door", new LegacyDoorSpec(
                    "hexie:block/door/sliding_door_25t_bottom",
                    "hexie:block/door/sliding_door_25t_upper",
                    "hexie:block/door/sliding_door_25t_bottom_lh",
                    "hexie:block/door/sliding_door_25t_upper_lh",
                    true),
            "original_25z_door", new LegacyDoorSpec(
                    "hexie:block/carriage/carriage25z/door/original_25z_door_bottom_hinge",
                    "hexie:block/carriage/carriage25z/door/original_25z_door_top_hinge",
                    "hexie:block/carriage/carriage25z/door/original_25z_door_bottom",
                    "hexie:block/carriage/carriage25z/door/original_25z_door_top",
                    false),
            "marshalled_cr200j_door", new LegacyDoorSpec(
                    "hexie:block/carriage/carriage_marshalled_cr200j/door/door_bottom_lh",
                    "hexie:block/carriage/carriage_marshalled_cr200j/door/door_top_lh",
                    "hexie:block/carriage/carriage_marshalled_cr200j/door/door_bottom",
                    "hexie:block/carriage/carriage_marshalled_cr200j/door/door_top",
                    false),
            "marshalled_cr200j_cabin_door", new LegacyDoorSpec(
                    "hexie:block/carriage/carriage_marshalled_cr200j/door/door_bottom_lh",
                    "hexie:block/carriage/carriage_marshalled_cr200j/door/door_top_lh_2",
                    "hexie:block/carriage/carriage_marshalled_cr200j/door/door_bottom",
                    "hexie:block/carriage/carriage_marshalled_cr200j/door/door_top_2",
                    false),
            "marshalled_cr200j_door_2", new LegacyDoorSpec(
                    "hexie:block/carriage/carriage_marshalled_cr200j/door/door_bottom_lh_2",
                    "hexie:block/carriage/carriage_marshalled_cr200j/door/door_top_lh",
                    "hexie:block/carriage/carriage_marshalled_cr200j/door/door_bottom_2",
                    "hexie:block/carriage/carriage_marshalled_cr200j/door/door_top",
                    true)
    );

    private static final Set<String> EMU_CUSTOM_DOORS = Set.of(
            "crh1a_psg_door",
            "crh2a_passenger_door",
            "crh2a_passenger_door_wide",
            "crh2a_cab_door"
    );

    private static final Set<String> OBJ_END_FACE_PATHS = Set.of(
            "end_face_marshalled_cr200j",
            "end_face_marshalled_cr200j_2"
    );

    private static final Map<String, String> STANDALONE_COUPLER_MODELS = Map.of(
            "universal_coupler", CouplerAdapterRules.KNUCKLE_MODEL,
            "general_janney_coupler", CouplerAdapterRules.KNUCKLE_MODEL,
            "scharfenberg_coupler", CouplerAdapterRules.SCHARFENBERG_MODEL,
            "crh2a_auto_coupler", CouplerAdapterRules.AUTO_MODEL
    );

    /** Exact authored NORTH-facing left-hinge bounds from {@code data/hexie/crh2a_parts/<panel>.json} for headless fallback. */
    private static final Map<String, AABB> BUILTIN_MARKING_PANEL_NORTH_BOUNDS = Map.of(
            "crh1a_panel_nowindow", new AABB(0.0, 0.0, -0.0625, 1.0, 2.0, 0.16249999999999998),
            "crh1a_panel_small_window", new AABB(0.0, 0.0, -0.0625, 1.0, 2.0, 0.16249999999999998),
            "crh1a_panel_wide_window", new AABB(-1.0, 0.0, -0.0625, 1.0, 2.0, 0.16249999999999998),
            "crh2a_panel_nowindow", new AABB(0.0, -0.00312375, -0.08746125000000005, 1.0, 2.0, 0.1875),
            "crh2a_panel_nowindow_thick", new AABB(0.0, 0.0, 0.03750000000000009, 1.0, 2.0, 0.1875),
            "crh2a_panel_small_window", new AABB(0.0, 0.0, 0.03749999999999998, 1.0, 2.0, 0.1875),
            "crh2a_panel_wide_window", new AABB(-1.0, 0.0, 0.03749999999999998, 1.0, 2.0, 0.1875),
            "carriage25g_panel_bottom", new AABB(0.0, 0.0, -0.0625, 1.0, 1.0, 0.0625),
            "carriage25g_panel_upper", new AABB(0.0, 0.0, -0.0625, 1.0, 1.0, 0.0625)
    );

    // ==================== Stateful Animation & Revision Tracking ====================

    private record DynamicCellEntry(
            Cell cell,
            String cellKey,
            BlockStateData state,
            Face facing) {}

    private record DynamicCellIndex(
            Map<Cell, BlockStateData> sourceCells,
            List<DynamicCellEntry> dynamicCells,
            List<DynamicCellEntry> tickableCells,
            List<DynamicCellEntry> couplerAndEndFaceCells,
            double cellsFloorOffset) {}

    private final Map<UUID, DynamicCellIndex> cellIndexByCarriage = new HashMap<>();
    private final Map<String, VectorTextSurface> cachedSurfaces = new HashMap<>();
    private final Map<Long, LinearChaser> chasers = new HashMap<>();
    private final Map<Long, Boolean> couplerCoupledState = new HashMap<>();
    private final Map<Long, Double> couplerAimYaw = new HashMap<>();
    private final Map<Long, WiperAndPartKinematics.Ss7dWiperController> ss7dWipers = new HashMap<>();
    private final Map<Long, WiperAndPartKinematics.Cr200jWiperChaser> cr200jWipers = new HashMap<>();
    private final Map<Long, HandleState> prevCabHandles = new HashMap<>();
    private final Map<Long, HandleState> currCabHandles = new HashMap<>();
    private final Map<Long, Long> meshRevs = new HashMap<>();
    private final Map<Long, Long> groupSigs = new HashMap<>();
    private final Map<Long, Long> groupRevs = new HashMap<>();
    private final Map<String, Long> surfaceSigs = new HashMap<>();
    private final Map<String, Long> surfaceRevs = new HashMap<>();
    private final Map<UUID, Set<Long>> childGroupsByCarriage = new HashMap<>();
    private Set<Long> spareLiveChildren;
    private Set<String> spareLiveSurfaces;
    private static final class CachedStaticAttachment {
        BlockStateData srcState;
        long bodyGid;
        long assetGen;
        long stickSig;
        List<String> texHashes;
        boolean hasDoorNode;
        WorkbenchModels.SceneConfig wbCfg;
        ActionGroupFrame frame;
    }

    private static final class CachedCarriageAttachments {
        final List<CarriageAttachmentsMsg.AttachmentEntry> sourceAttachments;
        final List<StickerEntry> carWindows;
        final List<StickerEntry> carDecals;
        final List<CarriageAttachmentsMsg.AttachmentEntry> signageAttachments;
        final List<BogeyAttachmentPayload> attachedBogeys;
        final Set<Cell> stickeredCells;
        final double attachedBogeyFloorOffset;
        long cachedOpeningsBodyGid = Long.MIN_VALUE;
        long cachedOpeningsAssetGen = Long.MIN_VALUE;
        long cachedOpeningsReadyMask = Long.MIN_VALUE;
        List<OpeningCutoutSubmission> cachedBodyOpenings = List.of();

        CachedCarriageAttachments(
                List<CarriageAttachmentsMsg.AttachmentEntry> sourceAttachments,
                List<StickerEntry> carWindows,
                List<StickerEntry> carDecals,
                List<CarriageAttachmentsMsg.AttachmentEntry> signageAttachments,
                List<BogeyAttachmentPayload> attachedBogeys,
                Set<Cell> stickeredCells,
                double attachedBogeyFloorOffset) {
            this.sourceAttachments = sourceAttachments;
            this.carWindows = carWindows;
            this.carDecals = carDecals;
            this.signageAttachments = signageAttachments;
            this.attachedBogeys = attachedBogeys;
            this.stickeredCells = stickeredCells;
            this.attachedBogeyFloorOffset = attachedBogeyFloorOffset;
        }
    }

    private static final class CachedCarriageRigidBundle {
        final Map<Cell, BlockStateData> cellsRef;
        final List<CarriageAttachmentsMsg.AttachmentEntry> attachmentsRef;
        final long bodyGid;
        final long assetGen;
        final double floorOffset;
        final long rigidGid;
        final ActionGroupFrame rigidFrame;
        final long stickeredPaintGid;
        final ActionGroupFrame stickeredPaintFrame;
        final List<OpeningCutoutSubmission> stickeredPaintOpenings;
        final boolean needBaseDefaults;
        final boolean needRoofDefaults;
        final boolean needOmniDefaults;
        final List<String> paintHashes;
        final List<String> wbHashes;
        final List<DynamicCellEntry> nonRigidCells;

        CachedCarriageRigidBundle(
                Map<Cell, BlockStateData> cellsRef,
                List<CarriageAttachmentsMsg.AttachmentEntry> attachmentsRef,
                long bodyGid,
                long assetGen,
                double floorOffset,
                long rigidGid,
                ActionGroupFrame rigidFrame,
                long stickeredPaintGid,
                ActionGroupFrame stickeredPaintFrame,
                List<OpeningCutoutSubmission> stickeredPaintOpenings,
                boolean needBaseDefaults,
                boolean needRoofDefaults,
                boolean needOmniDefaults,
                List<String> paintHashes,
                List<String> wbHashes,
                List<DynamicCellEntry> nonRigidCells) {
            this.cellsRef = cellsRef;
            this.attachmentsRef = attachmentsRef;
            this.bodyGid = bodyGid;
            this.assetGen = assetGen;
            this.floorOffset = floorOffset;
            this.rigidGid = rigidGid;
            this.rigidFrame = rigidFrame;
            this.stickeredPaintGid = stickeredPaintGid;
            this.stickeredPaintFrame = stickeredPaintFrame;
            this.stickeredPaintOpenings = stickeredPaintOpenings;
            this.needBaseDefaults = needBaseDefaults;
            this.needRoofDefaults = needRoofDefaults;
            this.needOmniDefaults = needOmniDefaults;
            this.paintHashes = paintHashes;
            this.wbHashes = wbHashes;
            this.nonRigidCells = nonRigidCells;
        }
    }

    private static final class CachedCarriageStaticSignage {
        final Map<Cell, BlockStateData> cellsRef;
        final List<CarriageAttachmentsMsg.AttachmentEntry> attachmentsRef;
        final long bodyGid;
        final List<VectorTextSurface> surfaces;
        final List<String> surfaceKeys;

        CachedCarriageStaticSignage(
                Map<Cell, BlockStateData> cellsRef,
                List<CarriageAttachmentsMsg.AttachmentEntry> attachmentsRef,
                long bodyGid,
                List<VectorTextSurface> surfaces,
                List<String> surfaceKeys) {
            this.cellsRef = cellsRef;
            this.attachmentsRef = attachmentsRef;
            this.bodyGid = bodyGid;
            this.surfaces = surfaces;
            this.surfaceKeys = surfaceKeys;
        }
    }

    private static final class CachedAnimFrames {
        long stateSig;
        long parentGid;
        RenderPose anchorPose;
        long[] childGids = new long[0];
        ActionGroupFrame[] frames = new ActionGroupFrame[0];
    }

    private static final class CachedPartnerEntry {
        UUID partnerCarId;
        Map<Cell, BlockStateData> partnerCellsRef;
        double relTx, relTy, relTz;
        double relQx, relQy, relQz, relQw;
        CoupledPartner result;
    }

    private static final class CachedWorldFpBatches {
        final List<DynamicCellEntry> allCellsRef;
        final List<StickerEntry> carWindowsRef;
        final List<StickerEntry> carDecalsRef;
        final long assetGen;
        final boolean needBase;
        final boolean needRoof;
        final boolean needOmni;
        final List<String> paintHashes;
        final List<ActionGroupFrame> frames;
        final List<DynamicCellEntry> remaining;

        CachedWorldFpBatches(
                List<DynamicCellEntry> allCellsRef,
                List<StickerEntry> carWindowsRef,
                List<StickerEntry> carDecalsRef,
                long assetGen,
                boolean needBase,
                boolean needRoof,
                boolean needOmni,
                List<String> paintHashes,
                List<ActionGroupFrame> frames,
                List<DynamicCellEntry> remaining) {
            this.allCellsRef = allCellsRef;
            this.carWindowsRef = carWindowsRef;
            this.carDecalsRef = carDecalsRef;
            this.assetGen = assetGen;
            this.needBase = needBase;
            this.needRoof = needRoof;
            this.needOmni = needOmni;
            this.paintHashes = paintHashes;
            this.frames = frames;
            this.remaining = remaining;
        }
    }

    private final Map<Long, CachedStaticAttachment> staticAttachmentCache = new HashMap<>();
    private final Map<UUID, CachedCarriageAttachments> attachmentsCacheByCarriage = new HashMap<>();
    private final Map<UUID, CachedCarriageRigidBundle> rigidBundleByCarriage = new HashMap<>();
    private final Map<UUID, CachedCarriageStaticSignage> staticSignageByCarriage = new HashMap<>();
    private final Map<UUID, CachedWorldFpBatches> worldFpBatchesByCarriage = new HashMap<>();
    private final Map<Long, CachedAnimFrames> animFramesCache = new HashMap<>();
    private final Map<Long, CachedPartnerEntry> partnerCache = new HashMap<>();
    private final Set<String> emittedSharedProceduralGeomIds = new HashSet<>();
    private final Map<UUID, Set<Long>> tickGroupsByCarriage = new HashMap<>();
    private final Map<UUID, Set<String>> surfaceIdsByCarriage = new HashMap<>();

    public CarriageDynamicVisualEmitter() {}

    public void clear() {
        cellIndexByCarriage.clear();
        cachedSurfaces.clear();
        staticAttachmentCache.clear();
        attachmentsCacheByCarriage.clear();
        rigidBundleByCarriage.clear();
        staticSignageByCarriage.clear();
        worldFpBatchesByCarriage.clear();
        animFramesCache.clear();
        partnerCache.clear();
        emittedSharedProceduralGeomIds.clear();
        chasers.clear();
        couplerCoupledState.clear();
        couplerAimYaw.clear();
        ss7dWipers.clear();
        cr200jWipers.clear();
        prevCabHandles.clear();
        currCabHandles.clear();
        meshRevs.clear();
        groupSigs.clear();
        groupRevs.clear();
        surfaceSigs.clear();
        surfaceRevs.clear();
        childGroupsByCarriage.clear();
        tickGroupsByCarriage.clear();
        surfaceIdsByCarriage.clear();
    }

    public void removeCarriage(UUID carriageId, RenderSubmission.Builder builder) {
        if (carriageId == null) return;
        cellIndexByCarriage.remove(carriageId);
        attachmentsCacheByCarriage.remove(carriageId);
        rigidBundleByCarriage.remove(carriageId);
        staticSignageByCarriage.remove(carriageId);
        worldFpBatchesByCarriage.remove(carriageId);
        Set<Long> children = childGroupsByCarriage.remove(carriageId);
        if (children != null) {
            for (Long gid : children) {
                if (builder != null) {
                    builder.removeGroup(gid);
                }
                evictChildState(gid);
            }
        }
        Set<Long> tickGroups = tickGroupsByCarriage.remove(carriageId);
        if (tickGroups != null) {
            for (Long gid : tickGroups) {
                if (children == null || !children.contains(gid)) {
                    evictChildState(gid);
                }
            }
        }
        Set<String> surfaces = surfaceIdsByCarriage.remove(carriageId);
        if (surfaces != null) {
            for (String sid : surfaces) {
                surfaceSigs.remove(sid);
                surfaceRevs.remove(sid);
                cachedSurfaces.remove(sid);
            }
        }
    }

    private void evictChildState(long gid) {
        staticAttachmentCache.remove(gid);
        animFramesCache.remove(gid);
        partnerCache.remove(gid);
        chasers.remove(gid);
        couplerCoupledState.remove(gid);
        couplerAimYaw.remove(gid);
        ss7dWipers.remove(gid);
        cr200jWipers.remove(gid);
        prevCabHandles.remove(gid);
        currCabHandles.remove(gid);
        meshRevs.remove(gid);
        groupSigs.remove(gid);
        groupRevs.remove(gid);
    }

    // ==================== Pure-Java Static Classification Helpers ====================

    /**
     * Returns {@code true} for cells fully rendered by a dynamic child group (omitted from static
     * carriage body compilation to prevent Z-fighting). Intentionally keeps {@code OBJRenderableEndFaceBlock}
     * static walls in static body parts while moving {@code StandaloneBogeyBlock} bolsters/EMU floors to
     * dynamic groups so live floorHeight/longitudinal/reversed settings update without baking into the floor.
     */
    public static boolean isDynamicallyReplacedInBody(BlockStateData b) {
        if (b == null || b.isAir()) {
            return false;
        }
        if (isStandaloneBogeyBlock(b)) {
            return true;
        }
        if (!"hexie".equals(b.blockId().namespace())) {
            return false;
        }
        String p = b.blockId().path();
        return "free_paint_panel".equals(p)
                || "free_paint_roof".equals(p)
                || "free_paint_omni".equals(p)
                || isFreePlaceBlock(b)
                || "model_workbench".equals(p)
                || isCustomRenderedDoorPath(p)
                || isStandaloneCouplerPath(p)
                || "pantograph".equals(p);
    }

    /** True for built-in or addon standalone bogey top blocks (excluding CRH2A integrated head roots). */
    public static boolean isStandaloneBogeyBlock(BlockStateData b) {
        if (b == null || b.isAir()) return false;
        if (BogeySupportResolver.isBuiltinBogeyBlock(b.blockId())) return true;
        return b.payloadAs(BogeyCellData.class).isPresent()
                && !BogeySupportResolver.isCrh2aHeadRoot(b);
    }

    public static boolean isCustomRenderedDoorPath(String path) {
        return path != null && (EMU_CUSTOM_DOORS.contains(path) || LEGACY_CUSTOM_DOORS.containsKey(path));
    }

    public static boolean supportsPassengerDoorFrame(String path) {
        return "crh2a_passenger_door".equals(path);
    }

    public static boolean isObjEndFacePath(String path) {
        return path != null && OBJ_END_FACE_PATHS.contains(path);
    }

    public static boolean isStandaloneCouplerPath(String path) {
        return path != null && STANDALONE_COUPLER_MODELS.containsKey(path);
    }

    public static String defaultCouplerModelId(String path) {
        if (path == null) return CouplerAdapterRules.KNUCKLE_MODEL;
        return STANDALONE_COUPLER_MODELS.getOrDefault(path, CouplerAdapterRules.KNUCKLE_MODEL);
    }

    public static boolean isFreePlacePath(String path) {
        if (path == null) return false;
        if ("free_place".equals(path) || "carriage25g_ac_kld29".equals(path) || "carriage25g_ac_kld40".equals(path)) {
            return true;
        }
        return FreePlaceModel.findByBlockId(BlockId.hexie(path))
                .filter(m -> !m.seat())
                .isPresent();
    }

    public static boolean isFreePlaceBlock(BlockStateData b) {
        if (b == null || b.isAir()) return false;
        if (b.payloadAs(FreePlaceCellData.class).isPresent()) return true;
        return "hexie".equals(b.blockId().namespace()) && isFreePlacePath(b.blockId().path());
    }

    public static boolean isCouplerOrEndFacePath(String path) {
        if (path == null) return false;
        return isStandaloneCouplerPath(path)
                || EndFaceDeformEmitter.isSupportedEndFace(path)
                || "crh1a_head".equals(path)
                || "ss7d_head".equals(path)
                || path.contains("coupler");
    }

    /** Derives a console {@link HandleState} from persisted Z0 {@link ConsoleCellData}. */
    public static HandleState handleStateFromCellData(BlockStateData state) {
        if (state == null) return HandleState.NEUTRAL;
        Optional<ConsoleCellData> opt = state.payloadAs(ConsoleCellData.class);
        if (opt.isEmpty()) return HandleState.NEUTRAL;
        ConsoleCellData data = opt.get();
        ConsoleKind kind = ConsoleKind.fromBlockPath(state.blockId().path());
        if (!data.controlValues().isEmpty()) {
            return HandleState.fromControlState(kind, new ControlState(data.controlValues()), ControlSurface.Animation.AT_TARGET);
        }
        return new HandleState(data.power(), data.brake(), data.reverser(), data.emergencyHandle(), data.automatic());
    }

    /** Recursively checks whether a {@link ModelWorkbenchCellData} tree contains any {@code DOOR} node. */
    public static boolean hasAnyDoorNode(ModelWorkbenchCellData data) {
        if (data == null || data.roots().isEmpty()) return false;
        for (ModelWorkbenchCellData.WorkbenchNode root : data.roots()) {
            if (hasDoorNodeCellRecursive(root, 0)) return true;
        }
        return false;
    }

    /** Recursively computes maximum {@code doorDurationTicks} across all {@code DOOR} nodes (min 2, default 20). */
    public static int maxDoorDurationTicks(ModelWorkbenchCellData data) {
        if (data == null || data.roots().isEmpty()) return DEFAULT_WORKBENCH_DOOR_DURATION_TICKS;
        int max = 0;
        for (ModelWorkbenchCellData.WorkbenchNode root : data.roots()) {
            max = Math.max(max, maxDoorDurationCellRecursive(root, 0));
        }
        return max > 0 ? Math.max(2, max) : DEFAULT_WORKBENCH_DOOR_DURATION_TICKS;
    }

    /** Recursively checks whether a {@link WorkbenchModels.SceneConfig} tree contains any {@code DOOR} node. */
    public static boolean hasAnyDoorNode(WorkbenchModels.SceneConfig cfg) {
        if (cfg == null || cfg.roots().isEmpty()) return false;
        for (WorkbenchModels.Node root : cfg.roots()) {
            if (hasDoorNodeSceneRecursive(root, 0)) return true;
        }
        return false;
    }

    /** Recursively computes maximum {@code doorDurationTicks} across a {@link WorkbenchModels.SceneConfig} tree. */
    public static int maxDoorDurationTicks(WorkbenchModels.SceneConfig cfg) {
        if (cfg == null || cfg.roots().isEmpty()) return DEFAULT_WORKBENCH_DOOR_DURATION_TICKS;
        int max = 0;
        for (WorkbenchModels.Node root : cfg.roots()) {
            max = Math.max(max, maxDoorDurationSceneRecursive(root, 0));
        }
        return max > 0 ? Math.max(2, max) : DEFAULT_WORKBENCH_DOOR_DURATION_TICKS;
    }

    private static boolean hasDoorNodeCellRecursive(ModelWorkbenchCellData.WorkbenchNode node, int depth) {
        if (node == null || depth > ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH) return false;
        if (node.nodeType() == ModelWorkbenchCellData.NodeType.DOOR) return true;
        for (ModelWorkbenchCellData.WorkbenchNode child : node.children()) {
            if (hasDoorNodeCellRecursive(child, depth + 1)) return true;
        }
        return false;
    }

    private static int maxDoorDurationCellRecursive(ModelWorkbenchCellData.WorkbenchNode node, int depth) {
        if (node == null || depth > ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH) return 0;
        int max = node.nodeType() == ModelWorkbenchCellData.NodeType.DOOR ? node.doorDurationTicks() : 0;
        for (ModelWorkbenchCellData.WorkbenchNode child : node.children()) {
            max = Math.max(max, maxDoorDurationCellRecursive(child, depth + 1));
        }
        return max;
    }

    private static boolean hasDoorNodeSceneRecursive(WorkbenchModels.Node node, int depth) {
        if (node == null || depth > WorkbenchModels.Node.MAX_DEPTH) return false;
        if (node.nodeType() == WorkbenchModels.NodeType.DOOR) return true;
        for (WorkbenchModels.Node child : node.children()) {
            if (hasDoorNodeSceneRecursive(child, depth + 1)) return true;
        }
        return false;
    }

    private static int maxDoorDurationSceneRecursive(WorkbenchModels.Node node, int depth) {
        if (node == null || depth > WorkbenchModels.Node.MAX_DEPTH) return 0;
        int max = node.nodeType() == WorkbenchModels.NodeType.DOOR ? node.doorDurationTicks() : 0;
        for (WorkbenchModels.Node child : node.children()) {
            max = Math.max(max, maxDoorDurationSceneRecursive(child, depth + 1));
        }
        return max;
    }

    /**
     * Resolves exact NORTH-facing exterior marking bounds for a modular panel block (CRH1A/CRH2A/25G),
     * loading {@link PartCellLayoutCatalog} when pack data resources are present and falling back to
     * exact authored JSON bounds in headless/standalone environments.
     */
    public static AABB resolveMarkingBounds(String blockPath, boolean rightHinge) {
        if (blockPath != null && !blockPath.isBlank()) {
            PartCellLayoutCatalog.PartLayout layout = PartCellLayoutCatalog.load(blockPath);
            if (layout.side()) {
                return layout.bounds(Face.NORTH, rightHinge);
            }
            AABB builtin = BUILTIN_MARKING_PANEL_NORTH_BOUNDS.get(blockPath);
            if (builtin != null) {
                return rightHinge ? PartCellLayoutCatalog.reflectX(builtin) : builtin;
            }
        }
        return new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 0.125);
    }

    /** Pure-Java custom door emitter supporting CRH1A, CRH2A (passenger/wide/cab), and all 6 legacy 2-part doors. */
    public static List<ModelPartRef> emitDoorParts(String path, Face facing, boolean leftSide,
                                                   boolean hasPassengerFrame, boolean reverseSlide, float progress) {
        if (path == null) return List.of();
        Face safeFacing = facing != null ? facing : Face.NORTH;
        if ("crh1a_psg_door".equals(path)) {
            return DoorRenderEmitter.emitCrh1aDoor(safeFacing, !leftSide, progress);
        }
        if ("crh2a_passenger_door_wide".equals(path)) {
            return DoorRenderEmitter.emitCrh2aDoor(DoorKinematics.Crh2DoorType.WIDE_PASSENGER,
                    safeFacing, leftSide, hasPassengerFrame, reverseSlide, progress);
        }
        if ("crh2a_passenger_door".equals(path)) {
            return DoorRenderEmitter.emitCrh2aDoor(DoorKinematics.Crh2DoorType.PASSENGER,
                    safeFacing, leftSide, hasPassengerFrame, reverseSlide, progress);
        }
        if ("crh2a_cab_door".equals(path)) {
            return DoorRenderEmitter.emitCrh2aDoor(DoorKinematics.Crh2DoorType.CAB,
                    safeFacing, leftSide, false, false, progress);
        }
        LegacyDoorSpec spec = LEGACY_CUSTOM_DOORS.get(path);
        if (spec != null) {
            String lower = leftSide ? spec.leftBottom() : spec.rightBottom();
            String upper = leftSide ? spec.leftTop() : spec.rightTop();
            return DoorRenderEmitter.emitLegacyTwoPartDoor(safeFacing, leftSide, spec.slideDoor(), progress, lower, upper);
        }
        return List.of();
    }

    /** Pure-Java OBJ end-face door emitter for CR200J end-face blocks. */
    public static List<ModelPartRef> emitObjEndFaceParts(String path, Face facing, boolean rotateDoorOverride, float progress) {
        if (!isObjEndFacePath(path)) return List.of();
        boolean hinged = "end_face_marshalled_cr200j_2".equals(path) || rotateDoorOverride;
        return DoorRenderEmitter.emitObjEndFaceDoors(
                facing != null ? facing : Face.NORTH, hinged, progress, OBJ_CR200J_DOOR_LEFT, OBJ_CR200J_DOOR_RIGHT);
    }

    // ==================== 20 Hz Animation Tick ====================

    /** Convenience overload reading cells from a {@link CarriageBody}. */
    public void tickCarriageAnimations(
            UUID trainId,
            UUID carId,
            RenderPose bodyPose,
            CarriageBody<?> body,
            long nowTick,
            RainProbe rainProbe,
            HandleLookup handleLookup) {
        if (body == null) return;
        tickCarriageAnimations(trainId, carId, bodyPose, body.cells(), nowTick, rainProbe, handleLookup);
    }

    /**
     * Advances ALL 20 Hz carriage animation state machines ONCE per client logic tick:
     * doors (discrete 100-tick EMU &amp; continuous linear), OBJ end-faces, couplers, 25G end doors,
     * CRH1A nose covers, CR200J fairings &amp; wipers, SS7D rain-probed dual wipers, driving console
     * handle smoothers, and {@code model_workbench} keyframed doors ({@code D3-05}).
     */
    private DynamicCellIndex indexForCarriage(UUID carId, Map<Cell, BlockStateData> cells) {
        if (cells == null || cells.isEmpty()) {
            return new DynamicCellIndex(Map.of(), List.of(), List.of(), List.of(), 0.0);
        }
        DynamicCellIndex cached = cellIndexByCarriage.get(carId);
        if (cached != null && cached.sourceCells() == cells) {
            return cached;
        }
        List<DynamicCellEntry> dynamics = new ArrayList<>(Math.min(32, cells.size()));
        List<DynamicCellEntry> tickables = new ArrayList<>(Math.min(16, cells.size()));
        List<DynamicCellEntry> couplers = new ArrayList<>(4);
        double floorOffset = 0.0;
        boolean foundFloorOffset = false;
        for (Map.Entry<Cell, BlockStateData> entry : cells.entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData b = entry.getValue();
            if (b == null || b.isAir()) continue;
            if (!foundFloorOffset && b.payload().isPresent()) {
                Optional<BogeyCellData> bd = b.payloadAs(BogeyCellData.class);
                if (bd.isPresent()) {
                    floorOffset = bd.get().floorHeightOffset();
                    foundFloorOffset = true;
                }
            }
            boolean standaloneBogey = isStandaloneBogeyBlock(b);
            if (!standaloneBogey && !"hexie".equals(b.blockId().namespace())) {
                continue;
            }
            Map<String, String> props = b.properties();
            String path = b.blockId().path();
            boolean isTickable = false;
            boolean isDynamic = standaloneBogey;
            boolean isCouplerCandidate = !standaloneBogey && isCouplerOrEndFacePath(path);
            if (!standaloneBogey) {
                if (isCustomRenderedDoorPath(path)) {
                    if (!"upper".equalsIgnoreCase(props.get("half"))) {
                        isDynamic = true;
                        isTickable = true;
                    }
                } else if (isObjEndFacePath(path)
                        || isStandaloneCouplerPath(path)
                        || "crh1a_head".equals(path)
                        || "cr200j_front".equals(path)
                        || "ss7d_head".equals(path)
                        || path.endsWith("_driving_console")
                        || "model_workbench".equals(path)) {
                    isDynamic = true;
                    isTickable = true;
                } else if (EndFaceDeformEmitter.isSupportedEndFace(path)) {
                    isDynamic = true;
                    isTickable = "carriage25g_endface_dc600".equals(path);
                } else if ("crh2a_head".equals(path)
                        || "crh2a_physical_head".equals(path)
                        || "pantograph".equals(path)
                        || "free_paint_panel".equals(path)
                        || "free_paint_roof".equals(path)
                        || "free_paint_omni".equals(path)
                        || isFreePlaceBlock(b)
                        || isPotentialSignageCell(path, props, b)) {
                    isDynamic = true;
                }
            }
            if (isDynamic || isCouplerCandidate) {
                DynamicCellEntry dce = new DynamicCellEntry(
                        cell, cellKey(cell), b, parseFace(props.get("facing")));
                if (isDynamic) {
                    dynamics.add(dce);
                }
                if (isTickable) {
                    tickables.add(dce);
                }
                if (isCouplerCandidate) {
                    couplers.add(dce);
                }
            }
        }
        DynamicCellIndex built = new DynamicCellIndex(
                cells,
                dynamics.isEmpty() ? List.of() : List.copyOf(dynamics),
                tickables.isEmpty() ? List.of() : List.copyOf(tickables),
                couplers.isEmpty() ? List.of() : List.copyOf(couplers),
                floorOffset);
        cellIndexByCarriage.put(carId, built);
        return built;
    }

    private void emitCachedSurface(
            RenderSubmission.Builder builder,
            String sid,
            long rev,
            java.util.function.Supplier<VectorTextSurface> supplier) {
        VectorTextSurface cached = cachedSurfaces.get(sid);
        if (cached != null && cached.revision() == rev) {
            builder.addVectorTextSurface(cached);
            return;
        }
        VectorTextSurface built = supplier.get();
        if (built != null) {
            cachedSurfaces.put(sid, built);
            builder.addVectorTextSurface(built);
        }
    }

    private static boolean isPotentialSignageCell(String path, Map<String, String> props, BlockStateData b) {
        if (b.payload().isPresent()) return true;
        String displays = props.get("displays");
        if (displays != null && !displays.isBlank() && !"none".equalsIgnoreCase(displays)) return true;
        return path.contains("electronic_signage")
                || path.contains("carriage_number_display")
                || "laquered_board_block".equals(path)
                || "laquered_board".equals(path)
                || path.contains("lacquered_board")
                || "train_bottom_panel_block".equals(path)
                || path.contains("carriage_type_sign")
                || "train_no_block".equals(path)
                || path.contains("carriage_no_sign")
                || "train_speed_block".equals(path)
                || path.contains("speed_sign")
                || "ground_station_sign".equals(path);
    }

    /**
     * Emits multi-part animated sub-assemblies (doors, couplers, wipers, console handles, fairings) as
     * per-part child groups with constant {@code StructureRevision} ({@code RenderPose.IDENTITY}) so
     * animation updates ONLY {@code ActionGroupFrame.currentPose} — ZERO {@code engine.structure()} calls
     * and ZERO {@code sectionsVersion++} bucket rebuilds (matching original {@code CreateContraptionGroups}).
     */
    private void emitPoseAnimatedParts(
            RenderSubmission.Builder builder,
            long baseGid,
            long parentGid,
            ActionGroupFrame.GroupKind kind,
            RenderPose anchorPose,
            List<ModelPartRef> parts,
            InstanceParams groupParams,
            Set<Long> liveChildren) {
        for (int i = 0, n = parts.size(); i < n; i++) {
            ModelPartRef part = parts.get(i);
            long childGid = baseGid ^ ((i + 1L) * 0x9E3779B97F4A7C15L);
            liveChildren.add(childGid);
            long rev = nextRev(childGid, Objects.hash(part.geometryId(), part.materialId(), part.params()));
            RenderPose pose = part.localPose().equals(RenderPose.IDENTITY)
                    ? anchorPose
                    : anchorPose.compose(part.localPose());
            builder.addGroup(new ActionGroupFrame(
                    childGid, parentGid, kind, rev, pose, Optional.empty(),
                    List.of(new ModelPartRef(part.geometryId(), part.materialId(), RenderPose.IDENTITY, part.params())),
                    groupParams));
        }
    }

    /**
     * Cached overload of {@link #emitPoseAnimatedParts}: when an animated sub-assembly's discrete state
     * signature and anchor pose are unchanged (e.g. closed doors, settled couplers on straight track,
     * steady console handles), reuses the exact cached {@link ActionGroupFrame} array with ZERO part
     * evaluation, ZERO {@code compose()} math, and ZERO heap allocations per moving frame.
     */
    private void emitPoseAnimatedPartsCached(
            RenderSubmission.Builder builder,
            long baseGid,
            long parentGid,
            ActionGroupFrame.GroupKind kind,
            RenderPose anchorPose,
            long stateSig,
            java.util.function.Supplier<List<ModelPartRef>> partsSupplier,
            InstanceParams groupParams,
            Set<Long> liveChildren) {
        CachedAnimFrames cached = animFramesCache.get(baseGid);
        if (cached != null
                && cached.stateSig == stateSig
                && cached.parentGid == parentGid
                && (cached.anchorPose == anchorPose || cached.anchorPose.equals(anchorPose))) {
            long[] gids = cached.childGids;
            ActionGroupFrame[] frames = cached.frames;
            for (int i = 0, n = frames.length; i < n; i++) {
                liveChildren.add(gids[i]);
                builder.addGroup(frames[i]);
            }
            return;
        }
        List<ModelPartRef> parts = partsSupplier.get();
        int n = parts.size();
        if (cached == null) {
            cached = new CachedAnimFrames();
            animFramesCache.put(baseGid, cached);
        }
        cached.stateSig = stateSig;
        cached.parentGid = parentGid;
        cached.anchorPose = anchorPose;
        if (n == 0) {
            cached.childGids = new long[0];
            cached.frames = new ActionGroupFrame[0];
            return;
        }
        // Co-moving layer batching (matching H:\hexie DoorGroups): merge parts sharing the exact same
        // localPose (e.g. door frame_body + frame_glass, leaf_body + leaf_glass) into ONE ActionGroupFrame.
        // Cuts CRH1A door groups 4 -> 2 and CRH2A door groups 3 -> 2 on BOTH carriages AND world, static AND moving!
        List<RenderPose> groupPoses = new ArrayList<>(Math.min(4, n));
        List<List<ModelPartRef>> groupParts = new ArrayList<>(Math.min(4, n));
        for (int i = 0; i < n; i++) {
            ModelPartRef part = parts.get(i);
            RenderPose lp = part.localPose();
            int match = -1;
            for (int gi = 0, gn = groupPoses.size(); gi < gn; gi++) {
                RenderPose existing = groupPoses.get(gi);
                if (existing == lp || existing.equals(lp)) {
                    match = gi;
                    break;
                }
            }
            ModelPartRef identityPart = new ModelPartRef(part.geometryId(), part.materialId(), RenderPose.IDENTITY, part.params());
            if (match >= 0) {
                groupParts.get(match).add(identityPart);
            } else {
                groupPoses.add(lp);
                List<ModelPartRef> list = new ArrayList<>(2);
                list.add(identityPart);
                groupParts.add(list);
            }
        }
        int gn = groupPoses.size();
        long[] gids = cached.childGids.length == gn ? cached.childGids : new long[gn];
        ActionGroupFrame[] frames = cached.frames.length == gn ? cached.frames : new ActionGroupFrame[gn];
        for (int gi = 0; gi < gn; gi++) {
            long childGid = baseGid ^ ((gi + 1L) * 0x9E3779B97F4A7C15L);
            gids[gi] = childGid;
            liveChildren.add(childGid);
            List<ModelPartRef> bucket = groupParts.get(gi);
            int sig = 17;
            for (int pi = 0, pn = bucket.size(); pi < pn; pi++) {
                ModelPartRef p = bucket.get(pi);
                sig = sig * 31 + Objects.hash(p.geometryId(), p.materialId(), p.params());
            }
            long rev = nextRev(childGid, sig);
            RenderPose lp = groupPoses.get(gi);
            RenderPose pose = lp.equals(RenderPose.IDENTITY) ? anchorPose : anchorPose.compose(lp);
            List<ModelPartRef> immutableParts = bucket.size() == 1 ? List.of(bucket.get(0)) : List.copyOf(bucket);
            ActionGroupFrame frame = new ActionGroupFrame(
                    childGid, parentGid, kind, rev, pose, Optional.empty(), immutableParts, groupParams);
            frames[gi] = frame;
            builder.addGroup(frame);
        }
        cached.childGids = gids;
        cached.frames = frames;
    }

    public void tickCarriageAnimations(
            UUID trainId,
            UUID carId,
            RenderPose bodyPose,
            Map<Cell, BlockStateData> cells,
            long nowTick,
            RainProbe rainProbe,
            HandleLookup handleLookup) {
        if (carId == null || cells == null || cells.isEmpty()) return;
        DynamicCellIndex index = indexForCarriage(carId, cells);
        List<DynamicCellEntry> tickables = index.tickableCells();
        if (tickables.isEmpty()) return;
        RenderPose safePose = bodyPose != null ? bodyPose : RenderPose.IDENTITY;
        RainProbe safeRain = rainProbe != null ? rainProbe : RainProbe.NEVER;
        HandleLookup safeHandles = handleLookup != null ? handleLookup : HandleLookup.NEUTRAL;
        Set<Long> tickGroups = tickGroupsByCarriage.computeIfAbsent(carId, k -> new HashSet<>());

        for (int ti = 0, tn = tickables.size(); ti < tn; ti++) {
            DynamicCellEntry dce = tickables.get(ti);
            Cell cell = dce.cell();
            BlockStateData b = dce.state();
            String path = b.blockId().path();
            Map<String, String> props = b.properties();
            String cKey = dce.cellKey();

            if (isCustomRenderedDoorPath(path)) {
                if ("upper".equalsIgnoreCase(props.get("half"))) continue;
                long gid = ActionGroupId.forMovingPart(carId, "door:" + cKey);
                tickGroups.add(gid);
                boolean open = isDoorOpen(props, b.payloadAs(DoorCellData.class));
                stepDoorChaser(gid, path, open);
            } else if (isObjEndFacePath(path)) {
                long gid = ActionGroupId.forMovingPart(carId, "endface:" + cKey);
                tickGroups.add(gid);
                boolean open = isObjEndFaceOpen(props, b.payloadAs(StationDeviceCellData.class));
                stepDoorChaser(gid, path, open);
            } else if (isStandaloneCouplerPath(path)) {
                long gid = ActionGroupId.forCoupler(carId, cKey);
                tickGroups.add(gid);
                boolean coupled = Boolean.TRUE.equals(couplerCoupledState.get(gid));
                boolean open = "true".equalsIgnoreCase(props.get("open"));
                String modelId = defaultCouplerModelId(path);
                boolean isCovered = modelId.contains("crh2_auto") || modelId.contains("crh2a_auto") || modelId.contains("tightlock");
                float target = isCovered ? ((coupled || open) ? 1.0f : 0.0f) : (coupled ? 0.0f : (open ? 1.0f : 0.0f));
                stepLinearChaser(gid, target, COUPLER_STEP);
            } else if ("carriage25g_endface_dc600".equals(path)) {
                long gid = EndFaceDeformEmitter.endFaceGroupId(carId, "ef_door:" + cKey);
                tickGroups.add(gid);
                boolean open = "true".equalsIgnoreCase(props.get("open"));
                stepDoorChaser(gid, path, open);
            } else if ("crh1a_head".equals(path)) {
                long gid = ActionGroupId.forMovingPart(carId, "crh1head:" + cKey);
                tickGroups.add(gid);
                boolean coupled = Boolean.TRUE.equals(couplerCoupledState.get(gid));
                boolean open = "true".equalsIgnoreCase(props.get("open"));
                stepLinearChaser(gid, (coupled || open) ? 1.0f : 0.0f, (float) (1.0 / CouplerCoverKinematics.CRH1_DURATION_TICKS));
            } else if ("cr200j_front".equals(path)) {
                long gid = ActionGroupId.forMovingPart(carId, "cr200fair:" + cKey);
                tickGroups.add(gid);
                Optional<HeadCellData.Cr200jFront> cr200j = b.payloadAs(HeadCellData.Cr200jFront.class);
                boolean fairingOpen = cr200j.map(HeadCellData.Cr200jFront::fairingOpen).orElse(false)
                        || "true".equalsIgnoreCase(props.get("open"));
                boolean wiperActive = cr200j.map(HeadCellData.Cr200jFront::windShieldActive).orElse(true);
                stepLinearChaser(gid, fairingOpen ? 1.0f : 0.0f, InterCarriageVisualEmitter.CR200J_FAIRING_PER_TICK);
                cr200jWipers.computeIfAbsent(gid, k -> new WiperAndPartKinematics.Cr200jWiperChaser()).tick(wiperActive);
            } else if ("ss7d_head".equals(path)) {
                long wiperGid = ActionGroupId.forMovingPart(carId, "wiper:" + cKey);
                tickGroups.add(wiperGid);
                Face facing = parseFace(props.get("facing"));
                WiperAndPartKinematics.Ss7dWiperController ctrl = ss7dWipers.computeIfAbsent(
                        wiperGid, k -> new WiperAndPartKinematics.Ss7dWiperController());
                ctrl.tick(nowTick, () -> {
                    Vec probeLocal = WiperAndPartKinematics.ss7dRainProbeLocal(facing)
                            .add(new Vec(cell.x(), cell.y(), cell.z()));
                    return safeRain.isRainingAt(safePose.transformPoint(probeLocal));
                });
                long hookGid = ActionGroupId.forCoupler(carId, "ss7d_hook:" + cKey);
                tickGroups.add(hookGid);
                boolean coupled = Boolean.TRUE.equals(couplerCoupledState.get(hookGid));
                boolean openKnuckle = !"false".equalsIgnoreCase(props.get("open")) && !coupled;
                stepLinearChaser(hookGid, openKnuckle ? 1.0f : 0.0f, COUPLER_STEP);
            } else if (path.endsWith("_driving_console")) {
                ConsoleKind kind = ConsoleKind.fromBlockPath(path);
                if (kind == ConsoleKind.CRH2A_STANDARD) continue;
                long gid = ActionGroupId.forMovingPart(carId, "cab:" + cKey);
                tickGroups.add(gid);
                HandleState target = safeHandles.forConsole(trainId, carId, cell, b);
                if (target == null) target = HandleState.NEUTRAL;
                HandleState prev = currCabHandles.getOrDefault(gid, target);
                prevCabHandles.put(gid, prev);
                currCabHandles.put(gid, prev.smoothToward(target));
            } else if ("model_workbench".equals(path)) {
                // D3-05 FIX: advance ModelWorkbench door chaser strictly at 20 Hz using recursive doorDurationTicks!
                Optional<ModelWorkbenchCellData> wbOpt = b.payloadAs(ModelWorkbenchCellData.class);
                if (wbOpt.isPresent() && hasAnyDoorNode(wbOpt.get())) {
                    long gid = ActionGroupId.forMovingPart(carId, "wb:" + cKey);
                    tickGroups.add(gid);
                    boolean open = props.containsKey("open")
                            ? "true".equalsIgnoreCase(props.get("open"))
                            : wbOpt.get().doorOpen();
                    int durTicks = maxDoorDurationTicks(wbOpt.get());
                    stepWorkbenchDoorChaser(gid, open, durTicks);
                }
            }
        }
    }

    // ==================== Per-Frame Pure-Java API-6 Emission ====================

    /** Convenience overload that deduplicates and emits Channel B dynamic textures directly into {@code builder}. */
    public void emitCarriageDynamics(CarriageEmitContext ctx, RenderSubmission.Builder builder) {
        Map<String, DynamicTextureSpec> localPending = new LinkedHashMap<>();
        emitCarriageDynamics(ctx, builder, localPending);
        for (DynamicTextureSpec spec : localPending.values()) {
            builder.addDynamicTexture(spec);
        }
    }

    /**
     * Emits all dynamic child {@link ActionGroupFrame}s, {@link VectorTextSurface}s, deformed bellows/cables,
     * headlights/taillights, Channel F window/decal openings, and procedural meshes for one running carriage.
     */
    public void emitCarriageDynamics(
            CarriageEmitContext ctx,
            RenderSubmission.Builder builder,
            Map<String, DynamicTextureSpec> pendingTextures) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(builder, "builder");

        Map<String, DynamicTextureSpec> localTexFallback = pendingTextures == null ? new LinkedHashMap<>() : null;
        Map<String, DynamicTextureSpec> texSink = pendingTextures != null ? pendingTextures : localTexFallback;

        UUID trainId = ctx.trainId();
        UUID carId = ctx.carriageId();
        long bodyGid = ctx.bodyGroupId();
        RenderPose bodyPose = ctx.bodyPose();
        Vec worldVelocity = ctx.worldVelocity();
        double speedMps = ctx.speedMps();
        float partialTick = ctx.partialTick();
        long gameTimeTicks = ctx.gameTimeTicks();
        AssetAvailability assets = ctx.assets();
        HandleLookup handleLookup = ctx.handleLookup();
        PartTriangleSource triangleSource = ctx.triangleSource();

        Set<Long> liveChildren = spareLiveChildren;
        spareLiveChildren = null;
        if (liveChildren == null) liveChildren = new HashSet<>(32);
        else liveChildren.clear();
        Set<String> liveSurfaces = spareLiveSurfaces;
        spareLiveSurfaces = null;
        if (liveSurfaces == null) liveSurfaces = new HashSet<>(16);
        else liveSurfaces.clear();
        String carKey = shortId(carId);
        HandleState trainHandles = handleLookup.forTrain(trainId);
        if (trainHandles == null) trainHandles = HandleState.NEUTRAL;
        int travelSign = Math.abs(speedMps) > 0.05
                ? (speedMps >= 0.0 ? 1 : -1)
                : (trainHandles.reverser() != 0 ? trainHandles.reverser() : 1);

        // 1. Cached typed attachment parsing (StickerAttachmentPayload, SignageAttachmentPayload, BogeyAttachmentPayload)
        CachedCarriageAttachments parsedAtt = resolveCachedAttachments(carId, ctx.attachments());
        List<StickerEntry> carWindows = parsedAtt.carWindows;
        List<StickerEntry> carDecals = parsedAtt.carDecals;
        List<CarriageAttachmentsMsg.AttachmentEntry> signageAttachments = parsedAtt.signageAttachments;
        List<BogeyAttachmentPayload> attachedBogeys = parsedAtt.attachedBogeys;
        for (int di = 0, dn = carDecals.size(); di < dn; di++) {
            String h = carDecals.get(di).decal().imageHash();
            queueTexture("decal:" + h, h, assets, texSink);
        }

        DynamicCellIndex cellIndex = indexForCarriage(carId, ctx.cells());
        double carriageFloorOffset = Double.isFinite(parsedAtt.attachedBogeyFloorOffset)
                ? parsedAtt.attachedBogeyFloorOffset
                : cellIndex.cellsFloorOffset();

        // 2. Unified carriage rigid-attachments group (running carriages only):
        //    merges all FreePlace seats/ACs, unstickered FreePaint panels/roofs/omnis, pantographs,
        //    bogey bolsters/floors, coupler static bases, and static workbenches into ONE rigid
        //    ActionGroupFrame (localPose = RenderPose.IDENTITY -> 0 quaternion compose, 1 shadow draw!).
        final boolean mergeRigid = bodyGid != ActionGroupFrame.ROOT_PARENT;
        final boolean useCachedStaticSignage = mergeRigid;
        List<DynamicCellEntry> cellsToEmit;
        if (mergeRigid) {
            CachedCarriageRigidBundle rigid = resolveOrBuildRigidBundle(
                    carId, carKey, bodyGid, ctx.cells(), ctx.attachments(), cellIndex,
                    parsedAtt, carriageFloorOffset, assets, builder);
            if (rigid.needBaseDefaults || rigid.needRoofDefaults || rigid.needOmniDefaults) {
                queueBuiltinDefaultTextures(assets, texSink, rigid.needRoofDefaults, rigid.needOmniDefaults);
            }
            for (int hi = 0, hn = rigid.paintHashes.size(); hi < hn; hi++) {
                String h = rigid.paintHashes.get(hi);
                queueTexture("paint:" + h, h, assets, texSink);
            }
            for (int hi = 0, hn = rigid.wbHashes.size(); hi < hn; hi++) {
                String h = rigid.wbHashes.get(hi);
                queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(h, false), h, assets, texSink);
                queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(h, true), h, assets, texSink);
            }
            if (rigid.rigidFrame != null) {
                liveChildren.add(rigid.rigidGid);
                builder.addGroup(rigid.rigidFrame);
            }
            // Emit ALL stickered FreePaint cells of this carriage as ONE single carriage-level cut group
            // (hits StickerModifiedModelCache -> append-only RAM + .hxsm disk + shared GPU SharedInstance!).
            if (rigid.stickeredPaintFrame != null) {
                liveChildren.add(rigid.stickeredPaintGid);
                builder.addGroup(rigid.stickeredPaintFrame);
                List<OpeningCutoutSubmission> spOps = rigid.stickeredPaintOpenings;
                for (int oi = 0, on = spOps.size(); oi < on; oi++) {
                    builder.addOpening(spOps.get(oi));
                }
            }
            cellsToEmit = rigid.nonRigidCells;

            // Emit all cached static carriage signage & head plates in one tight O(N) loop!
            CachedCarriageStaticSignage staticSign = resolveOrBuildStaticSignage(
                    carId, carKey, bodyGid, ctx.cells(), ctx.attachments(), cellIndex,
                    signageAttachments, ctx.triangleSource());
            List<VectorTextSurface> staticSurfs = staticSign.surfaces;
            for (int si = 0, sn = staticSurfs.size(); si < sn; si++) {
                builder.addVectorTextSurface(staticSurfs.get(si));
            }
            List<String> staticKeys = staticSign.surfaceKeys;
            for (int ki = 0, kn = staticKeys.size(); ki < kn; ki++) {
                liveSurfaces.add(staticKeys.get(ki));
            }
        } else {
            for (BogeyAttachmentPayload bp : attachedBogeys) {
                emitAttachedBogeyBolster(carId, bodyGid, bp, liveChildren, builder);
            }
            cellsToEmit = emitWorldFreePaintSectionBatches(
                    carId, cellIndex.dynamicCells(), parsedAtt.carWindows, parsedAtt.carDecals,
                    assets, texSink, liveChildren, builder);
        }

        for (int di = 0, dn = cellsToEmit.size(); di < dn; di++) {
            DynamicCellEntry dce = cellsToEmit.get(di);
            Cell cell = dce.cell();
            BlockStateData b = dce.state();
            Map<String, String> props = b.properties();
            String cKey = dce.cellKey();

            // 0. Standalone Bogey Top Bolster & Separate EMU Floor (carriageView = true, follows BogeyCellData!)
            if (isStandaloneBogeyBlock(b)) {
                emitStandaloneBogeyTop(carId, bodyGid, cell, cKey, b, props, liveChildren, builder);
                continue;
            }

            String path = b.blockId().path();
            Face facing = dce.facing();

            // 1. Custom Rendered Doors & CRH1/CRH2 Doors
            if (isCustomRenderedDoorPath(path)) {
                if ("upper".equalsIgnoreCase(props.get("half"))) continue;
                long gid = ActionGroupId.forMovingPart(carId, "door:" + cKey);
                Optional<DoorCellData> doorData = b.payloadAs(DoorCellData.class);
                boolean open = isDoorOpen(props, doorData);
                float prog = sampleChaser(gid, open ? 1.0f : 0.0f, partialTick);
                boolean leftSide = !"right".equalsIgnoreCase(props.get("hinge"));
                boolean supportsFrame = supportsPassengerDoorFrame(path);
                boolean hasFrame = supportsFrame && doorData.map(DoorCellData::passengerFrame).orElse(true);
                boolean revSlide = supportsFrame && doorData.map(DoorCellData::reverseSlide).orElse(false);
                long doorSig = (((long) System.identityHashCode(b)) << 32)
                        ^ (Float.floatToIntBits(prog) & 0xFFFFFFFFL)
                        ^ ((leftSide ? 1L : 0L) << 1) ^ ((hasFrame ? 1L : 0L) << 2) ^ ((revSlide ? 1L : 0L) << 3);
                emitPoseAnimatedPartsCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        doorSig, () -> emitDoorParts(path, facing, leftSide, hasFrame, revSlide, prog),
                        InstanceParams.DEFAULT, liveChildren);
                continue;
            }

            // 2. OBJ End-Face Doors (static end-face wall stays in carriage static body)
            if (isObjEndFacePath(path)) {
                long gid = ActionGroupId.forMovingPart(carId, "endface:" + cKey);
                Optional<StationDeviceCellData> devData = b.payloadAs(StationDeviceCellData.class)
                        .filter(d -> d.kind() == StationDeviceCellData.DeviceKind.OBJ_RENDERABLE_END_FACE);
                boolean open = isObjEndFaceOpen(props, devData);
                boolean rotateDoor = "end_face_marshalled_cr200j_2".equals(path)
                        || devData.map(StationDeviceCellData::isRotateDoor).orElse(false);
                float prog = sampleChaser(gid, open ? 1.0f : 0.0f, partialTick);
                long efSig = (((long) System.identityHashCode(b)) << 32)
                        ^ (Float.floatToIntBits(prog) & 0xFFFFFFFFL)
                        ^ (rotateDoor ? 1L : 0L);
                emitPoseAnimatedPartsCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        efSig, () -> emitObjEndFaceParts(path, facing, rotateDoor, prog),
                        InstanceParams.DEFAULT, liveChildren);
                continue;
            }

            // 3. Standalone Couplers & Rescue / Reversible Adapter Stacks
            if (isStandaloneCouplerPath(path)) {
                long gid = ActionGroupId.forCoupler(carId, cKey);
                liveChildren.add(gid);
                boolean inStaticWorld = bodyGid == ActionGroupFrame.ROOT_PARENT;
                boolean open = "true".equalsIgnoreCase(props.get("open"));
                String modelId = defaultCouplerModelId(path);
                boolean isCovered = modelId.contains("crh2_auto") || modelId.contains("crh2a_auto") || modelId.contains("tightlock");
                Optional<CouplerCellData> couplerData = b.payloadAs(CouplerCellData.class);
                CouplerCellData.AdapterRecord adapter = couplerData.flatMap(CouplerCellData::adapter).orElse(null);
                CoupledPartner cp = inStaticWorld ? null : resolveCoupledPartnerCached(
                        gid, carId, bodyPose, cell, path, facing, ctx.composition(), ctx.interpolatedAllPoses(), ctx.partnerCellsLookup());
                couplerCoupledState.put(gid, cp != null);
                float targetProg = isCovered ? ((cp != null || open) ? 1.0f : 0.0f) : (cp != null ? 0.0f : (open ? 1.0f : 0.0f));
                float prog = sampleChaser(gid, targetProg, partialTick);
                float adapterKnuckle = cp != null
                        ? 0.0f
                        : couplerData.flatMap(CouplerCellData::rescueKnuckle)
                                .map(rk -> rk.progress(gameTimeTicks, partialTick))
                                .orElse(adapter != null ? 1.0f : prog);

                if (inStaticWorld) {
                    // Static world block already renders base/body/pins via vanilla chunk meshing;
                    // emit ONLY animated knuckle, hinged covers, and mounted rescue adapters (verbatim JanneyCouplerRenderer).
                    long wSig = (((long) System.identityHashCode(b)) << 32)
                            ^ (Float.floatToIntBits(prog) * 31L)
                            ^ (Float.floatToIntBits(adapterKnuckle) * 17L);
                    emitPoseAnimatedPartsCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.COUPLER,
                            RenderPose.translated(cell.x(), cell.y(), cell.z()),
                            wSig, () -> emitWorldCouplerDynamicParts(modelId, facing, prog, adapter, adapterKnuckle),
                            InstanceParams.DEFAULT, liveChildren);
                } else {
                    // Running carriage coupler (verbatim SnapshotCouplerRenderer / CoveredCouplerRenderer):
                    // - Static coupler base is already merged into rigid_attach when mergeRigid is active;
                    // - Body-attached covers (e.g. CRH2A hinged covers) remain mounted on the car body at cell.y (yShift = 0).
                    double yShift = -carriageFloorOffset;
                    if (!mergeRigid) {
                        long baseGid = gid ^ 0x42415345L;
                        List<ModelPartRef> baseParts = CouplerRenderEmitter.emitAttachedBase(modelId, facing);
                        if (!baseParts.isEmpty()) {
                            liveChildren.add(baseGid);
                            long bRev = nextRev(baseGid, Objects.hash("base", modelId, facing.ordinal()));
                            builder.addGroup(new ActionGroupFrame(
                                    baseGid, bodyGid, ActionGroupFrame.GroupKind.COUPLER, bRev,
                                    RenderPose.translated(cell.x(), cell.y() + yShift, cell.z()),
                                    Optional.empty(), baseParts, InstanceParams.DEFAULT));
                        }
                    }
                    long coverGid = gid ^ 0x434F5652L;
                    long coverSig = (((long) modelId.hashCode()) << 32)
                            ^ (Float.floatToIntBits(prog) * 31L) ^ facing.ordinal();
                    emitPoseAnimatedPartsCached(builder, coverGid, bodyGid, ActionGroupFrame.GroupKind.COUPLER,
                            RenderPose.translated(cell.x(), cell.y(), cell.z()),
                            coverSig, () -> CouplerRenderEmitter.emitAttachedCovers(modelId, facing, prog),
                            InstanceParams.DEFAULT, liveChildren);
                    Vec pivot = rotatedBlockPoint(cell, facing, CouplerRenderEmitter.armPivotForBlock(path))
                            .add(new Vec(0.0, yShift, 0.0));
                    double restYaw = facingYawRadians(facing);
                    double desiredYaw = restYaw;
                    if (cp != null) {
                        Vec dir = cp.partnerContactInMyBody().subtract(pivot);
                        if (Math.hypot(dir.x(), dir.z()) > 1e-6) {
                            desiredYaw = Math.atan2(-dir.x(), -dir.z());
                        }
                    }
                    double smoothYaw = smoothCouplerYaw(gid, desiredYaw, cp != null);
                    float armProgress = isCovered ? 0.0f : prog;
                    long armSig = (((long) System.identityHashCode(b)) << 32)
                            ^ (Float.floatToIntBits(armProgress) * 31L)
                            ^ (Float.floatToIntBits(adapterKnuckle) * 17L)
                            ^ Double.doubleToLongBits(smoothYaw);
                    emitPoseAnimatedPartsCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.COUPLER,
                            RenderPose.rigid(pivot, Quat.rotationY(smoothYaw)),
                            armSig, () -> emitPivotLocalCouplerArm(modelId, armProgress, adapter, adapterKnuckle),
                            InstanceParams.DEFAULT, liveChildren);
                }
                continue;
            }

            // 3b. Gangway End-Faces: Textured Deformed Corridor Bellows, 25G Swinging Door, Cables, Arm & Markings
            if (EndFaceDeformEmitter.isSupportedEndFace(path)) {
                // Use base rail poses (excluding out-of-phase hunting sway) so straight-track cruising
                // produces ZERO spurious bellows/cable structure rebuilds.
                RenderPose myBasePose = ctx.baseAllPoses().getOrDefault(carId, bodyPose);
                long efPartnerKey = ActionGroupId.forCoupler(carId, "ef_base:" + cKey);
                CoupledPartner cp = bodyGid == ActionGroupFrame.ROOT_PARENT ? null : resolveCoupledPartnerCached(
                        efPartnerKey, carId, myBasePose, cell, path, facing, ctx.composition(), ctx.baseAllPoses(), ctx.partnerCellsLookup());
                BellowsDeformation.PartnerMount partnerInBlockFrame = cp != null ? cp.partnerBlockLocalMount() : null;
                boolean doorOpen = "true".equalsIgnoreCase(props.get("open"));
                long doorChaserId = EndFaceDeformEmitter.endFaceGroupId(carId, "ef_door:" + cKey);
                float doorProg = EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)
                        ? sampleChaser(doorChaserId, doorOpen ? 1.0f : 0.0f, partialTick)
                        : 0.0f;
                String variant = props.getOrDefault("variant", "original");
                EndFaceDeformEmitter.emitCarriageEndFace(
                        builder, triangleSource, carId, bodyGid, cell, path, facing, variant, doorProg,
                        partnerInBlockFrame,
                        cp != null ? cp.partnerCarId() : null,
                        cp != null ? cp.partnerPath() : null,
                        cp != null ? cp.partnerVariant() : null,
                        liveChildren, this::nextRev);

                Optional<CouplerCellData> couplerData = b.payloadAs(CouplerCellData.class);
                if (bodyGid != ActionGroupFrame.ROOT_PARENT) {
                    long armGid = ActionGroupId.forCoupler(carId, "ef_arm:" + cKey);
                    liveChildren.add(armGid);
                    CouplerCellData.AdapterRecord adapter = couplerData.flatMap(CouplerCellData::adapter).orElse(null);
                    float adapterKnuckle = cp != null
                            ? 0.0f
                            : couplerData.flatMap(CouplerCellData::rescueKnuckle)
                                    .map(rk -> rk.progress(gameTimeTicks, partialTick))
                                    .orElse(1.0f);
                    Vec pivot = rotatedBlockPoint(cell, facing, CouplerRenderEmitter.armPivotForBlock(path))
                            .add(new Vec(0.0, -carriageFloorOffset, 0.0));
                    double desiredYaw = facingYawRadians(facing);
                    if (cp != null) {
                        Vec dir = cp.partnerContactInMyBody().subtract(pivot);
                        if (Math.hypot(dir.x(), dir.z()) > 1e-6) {
                            desiredYaw = Math.atan2(-dir.x(), -dir.z());
                        }
                    }
                    double smoothYaw = smoothCouplerYaw(armGid, desiredYaw, cp != null);
                    float armProg = cp != null ? 0.0f : 1.0f;
                    long armSig = (((long) System.identityHashCode(b)) << 32)
                            ^ (Float.floatToIntBits(armProg) * 31L)
                            ^ (Float.floatToIntBits(adapterKnuckle) * 17L)
                            ^ Double.doubleToLongBits(smoothYaw);
                    emitPoseAnimatedPartsCached(builder, armGid, bodyGid, ActionGroupFrame.GroupKind.COUPLER,
                            RenderPose.rigid(pivot, Quat.rotationY(smoothYaw)),
                            armSig, () -> emitPivotLocalCouplerArm(path, armProg, adapter, adapterKnuckle),
                            InstanceParams.DEFAULT, liveChildren);
                }

                if (!useCachedStaticSignage && EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)) {
                    CouplerCellData.EndFace25gMarkingsData markings = couplerData
                            .flatMap(CouplerCellData::endFace25g)
                            .orElse(CouplerCellData.EndFace25gMarkingsData.DEFAULT);
                    String sid = "cef25_" + carKey + "_" + cellUnderscoreKey(cell);
                    long mRev = nextSurfaceRev(sid, Objects.hash(markings, facing.ordinal()), liveSurfaces);
                    HeadPlateSurfaceEmitter.emitCarriage25gEndFace(builder, sid, bodyGid, mRev, cell, facing, markings);
                }
                continue;
            }

            // 3c. CRH1A Head Phased Nose Covers + Articulating Coupler Arm + Headlights/Taillights
            if ("crh1a_head".equals(path)) {
                long gid = ActionGroupId.forMovingPart(carId, "crh1head:" + cKey);
                liveChildren.add(gid);
                CoupledPartner cp = bodyGid == ActionGroupFrame.ROOT_PARENT ? null : resolveCoupledPartnerCached(
                        gid, carId, bodyPose, cell, path, facing, ctx.composition(), ctx.interpolatedAllPoses(), ctx.partnerCellsLookup());
                couplerCoupledState.put(gid, cp != null);
                boolean open = "true".equalsIgnoreCase(props.get("open")) || cp != null;
                Optional<HeadCellData.Crh1Head> crh1Opt = b.payloadAs(HeadCellData.Crh1Head.class);
                double nowTicks = gameTimeTicks + (double) partialTick;
                float prog = (cp == null && crh1Opt.isPresent() && crh1Opt.get().hasAnimation())
                        ? crh1Opt.get().progress(open, nowTicks)
                        : sampleChaser(gid, open ? 1.0f : 0.0f, partialTick);
                long coverSig = (Float.floatToIntBits(prog) * 31L) ^ facing.ordinal();
                emitPoseAnimatedPartsCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        coverSig, () -> InterCarriageVisualEmitter.emitCrh1aHeadCoupler(facing, prog, false),
                        InstanceParams.DEFAULT, liveChildren);

                long armGid = ActionGroupId.forCoupler(carId, "crh1arm:" + cKey);
                Vec pivot = rotatedBlockPoint(cell, facing, InterCarriageVisualEmitter.CRH1A_ARM_ORIGIN)
                        .add(new Vec(0.0, bodyGid != ActionGroupFrame.ROOT_PARENT ? -carriageFloorOffset : 0.0, 0.0));
                double desiredYaw = facingYawRadians(facing);
                if (cp != null) {
                    Vec dir = cp.partnerContactInMyBody().subtract(pivot);
                    if (Math.hypot(dir.x(), dir.z()) > 1e-6) {
                        desiredYaw = Math.atan2(-dir.x(), -dir.z());
                    }
                }
                double smoothYaw = smoothCouplerYaw(armGid, desiredYaw, cp != null);
                long armSig = (Float.floatToIntBits(prog) * 31L) ^ Double.doubleToLongBits(smoothYaw);
                emitPoseAnimatedPartsCached(builder, armGid, bodyGid, ActionGroupFrame.GroupKind.COUPLER,
                        RenderPose.rigid(pivot, Quat.rotationY(smoothYaw)),
                        armSig, () -> CouplerRenderEmitter.emitMovingArm("crh1a_head", prog, "", 0.0f),
                        InstanceParams.DEFAULT, liveChildren);
                continue;
            }

            // 3d. CR200J Front Hinged Fairings + Two-Stage Windshield Wiper (ZERO head plates!)
            if ("cr200j_front".equals(path)) {
                long gid = ActionGroupId.forMovingPart(carId, "cr200fair:" + cKey);
                liveChildren.add(gid);
                Optional<HeadCellData.Cr200jFront> cr200jOpt = b.payloadAs(HeadCellData.Cr200jFront.class);
                boolean open = cr200jOpt.map(HeadCellData.Cr200jFront::fairingOpen).orElse(false)
                        || "true".equalsIgnoreCase(props.get("open"));
                float prog = sampleChaser(gid, open ? 1.0f : 0.0f, partialTick);
                WiperAndPartKinematics.Cr200jWiperChaser ws = cr200jWipers.get(gid);
                float wiperProg = ws != null ? ws.value(partialTick) : 0.5f;
                long fairSig = (Float.floatToIntBits(prog) * 31L)
                        ^ (Float.floatToIntBits(wiperProg) * 17L) ^ facing.ordinal();
                emitPoseAnimatedPartsCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        fairSig, () -> InterCarriageVisualEmitter.emitCr200jHeadParts(facing, prog, wiperProg),
                        InstanceParams.DEFAULT, liveChildren);
                continue;
            }

            // 4. Pantograph (matches original PantographBlock open/off & facing state)
            if ("pantograph".equals(path)) {
                long gid = ActionGroupId.forMovingPart(carId, "panto:" + cKey);
                liveChildren.add(gid);
                boolean open = "true".equalsIgnoreCase(props.get("open"));
                String half = props.getOrDefault("half", "bottom");
                boolean powered = "true".equalsIgnoreCase(props.get("powered"));
                boolean waterlogged = "true".equalsIgnoreCase(props.get("waterlogged"));
                String stateKey = "blockstate:hexie:pantograph[facing=" + facing.name().toLowerCase(Locale.ROOT)
                        + ",half=" + half + ",open=" + open
                        + ",powered=" + powered + ",waterlogged=" + waterlogged + "]";
                long rev = nextRev(gid, Objects.hash(path, facing.ordinal(), open, half, powered, waterlogged));
                builder.addGroup(new ActionGroupFrame(
                        gid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART, rev,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        Optional.empty(),
                        List.of(ModelPartRef.of(stateKey, "cutout")),
                        InstanceParams.DEFAULT));
                continue;
            }

            // 5. FreePaint Panel (shared content-addressed geomId + cell-local Channel F cutouts)
            if ("free_paint_panel".equals(path)) {
                long gid = ActionGroupId.forMovingPart(carId, "fpp:" + cKey);
                liveChildren.add(gid);
                long stickSig = emitCellLocalCarriageStickers(builder, gid, cell, carWindows, carDecals);
                long curAssetGen = assets.assetGeneration();
                queueBuiltinDefaultTextures(assets, texSink, false, false);
                CachedStaticAttachment cached = staticAttachmentCache.get(gid);
                if (cached != null && cached.srcState == b && cached.bodyGid == bodyGid
                        && cached.assetGen == curAssetGen && cached.stickSig == stickSig && cached.frame != null) {
                    List<String> hashes = cached.texHashes;
                    for (int hi = 0, hn = hashes.size(); hi < hn; hi++) {
                        String h = hashes.get(hi);
                        queueTexture("paint:" + h, h, assets, texSink);
                    }
                    builder.addGroup(cached.frame);
                    continue;
                }
                PanelConfig cfg = b.payloadAs(FreePaintPanelCellData.class)
                        .map(PanelConfig::fromCellData)
                        .orElse(PanelConfig.DEFAULT);
                List<String> hashes = List.copyOf(cfg.allReferencedHashes());
                long readyMask = 0L;
                for (int hi = 0, hn = hashes.size(); hi < hn; hi++) {
                    String h = hashes.get(hi);
                    queueTexture("paint:" + h, h, assets, texSink);
                    if (assets.hasTexture(h)) readyMask = readyMask * 31L + (hi + 1L);
                }
                long cfgSig = cfg.renderSignature();
                String geomId = "hexie:fpp_cfg:" + Long.toHexString(cfgSig) + "_" + facing.ordinal() + "_" + Long.toHexString(readyMask);
                if (emittedSharedProceduralGeomIds.add(geomId) && !assets.hasCompiledGeometry(geomId, 1L)) {
                    builder.addProceduralMesh(CustomSceneEmitter.buildFreePaintPanelMesh(
                            geomId, 1L, 0.0, 0.0, 0.0, facing, cfg, assets::hasTexture));
                }
                long rev = nextRev(gid, (cfgSig * 31L + facing.ordinal() * 17L + readyMask) ^ (stickSig * 131L));
                ActionGroupFrame.GroupKind kind = bodyGid == ActionGroupFrame.ROOT_PARENT
                        ? ActionGroupFrame.GroupKind.STATIC_WORLD : ActionGroupFrame.GroupKind.ATTACHMENT;
                ActionGroupFrame frame = new ActionGroupFrame(
                        gid, bodyGid, kind, rev,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        Optional.empty(),
                        List.of(ModelPartRef.of(geomId, CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID)),
                        InstanceParams.DEFAULT);
                CachedStaticAttachment entry = cached != null ? cached : new CachedStaticAttachment();
                entry.srcState = b;
                entry.bodyGid = bodyGid;
                entry.assetGen = curAssetGen;
                entry.stickSig = stickSig;
                entry.texHashes = hashes;
                entry.frame = frame;
                staticAttachmentCache.put(gid, entry);
                builder.addGroup(frame);
                continue;
            }

            // 6. FreePaint Roof (shared content-addressed geomId + cell-local Channel F cutouts)
            if ("free_paint_roof".equals(path)) {
                long gid = ActionGroupId.forMovingPart(carId, "fpr:" + cKey);
                liveChildren.add(gid);
                long stickSig = emitCellLocalCarriageStickers(builder, gid, cell, carWindows, carDecals);
                long curAssetGen = assets.assetGeneration();
                queueBuiltinDefaultTextures(assets, texSink, true, false);
                CachedStaticAttachment cached = staticAttachmentCache.get(gid);
                if (cached != null && cached.srcState == b && cached.bodyGid == bodyGid
                        && cached.assetGen == curAssetGen && cached.stickSig == stickSig && cached.frame != null) {
                    List<String> hashes = cached.texHashes;
                    for (int hi = 0, hn = hashes.size(); hi < hn; hi++) {
                        String h = hashes.get(hi);
                        queueTexture("paint:" + h, h, assets, texSink);
                    }
                    builder.addGroup(cached.frame);
                    continue;
                }
                RoofConfig cfg = b.payloadAs(FreePaintRoofCellData.class)
                        .map(RoofConfig::fromCellData)
                        .orElse(RoofConfig.DEFAULT);
                boolean acOpen = "true".equalsIgnoreCase(props.get("open"));
                List<String> hashes = List.copyOf(cfg.allReferencedHashes());
                long readyMask = 0L;
                for (int hi = 0, hn = hashes.size(); hi < hn; hi++) {
                    String h = hashes.get(hi);
                    queueTexture("paint:" + h, h, assets, texSink);
                    if (assets.hasTexture(h)) readyMask = readyMask * 31L + (hi + 1L);
                }
                long cfgSig = CustomSceneEmitter.roofSignature(cfg);
                String geomId = "hexie:fpr_cfg:" + Long.toHexString(cfgSig) + "_" + facing.ordinal()
                        + "_" + (acOpen ? 1 : 0) + "_" + Long.toHexString(readyMask);
                if (emittedSharedProceduralGeomIds.add(geomId) && !assets.hasCompiledGeometry(geomId, 1L)) {
                    builder.addProceduralMesh(CustomSceneEmitter.buildFreePaintRoofMesh(
                            geomId, 1L, facing, cfg, acOpen, assets::hasTexture));
                }
                long rev = nextRev(gid, (cfgSig * 31L + facing.ordinal() * 13L + (acOpen ? 1L : 0L) + readyMask) ^ (stickSig * 131L));
                ActionGroupFrame.GroupKind kind = bodyGid == ActionGroupFrame.ROOT_PARENT
                        ? ActionGroupFrame.GroupKind.STATIC_WORLD : ActionGroupFrame.GroupKind.ATTACHMENT;
                ActionGroupFrame frame = new ActionGroupFrame(
                        gid, bodyGid, kind, rev,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        Optional.empty(),
                        List.of(ModelPartRef.of(geomId, "solid")),
                        InstanceParams.DEFAULT);
                CachedStaticAttachment entry = cached != null ? cached : new CachedStaticAttachment();
                entry.srcState = b;
                entry.bodyGid = bodyGid;
                entry.assetGen = curAssetGen;
                entry.stickSig = stickSig;
                entry.texHashes = hashes;
                entry.frame = frame;
                staticAttachmentCache.put(gid, entry);
                builder.addGroup(frame);
                continue;
            }

            // 6b. FreePaint Omni (shared content-addressed geomId + cell-local Channel F cutouts)
            if ("free_paint_omni".equals(path)) {
                long gid = ActionGroupId.forMovingPart(carId, "fpo:" + cKey);
                liveChildren.add(gid);
                long stickSig = emitCellLocalCarriageStickers(builder, gid, cell, carWindows, carDecals);
                long curAssetGen = assets.assetGeneration();
                queueBuiltinDefaultTextures(assets, texSink, false, true);
                CachedStaticAttachment cached = staticAttachmentCache.get(gid);
                if (cached != null && cached.srcState == b && cached.bodyGid == bodyGid
                        && cached.assetGen == curAssetGen && cached.stickSig == stickSig && cached.frame != null) {
                    List<String> hashes = cached.texHashes;
                    for (int hi = 0, hn = hashes.size(); hi < hn; hi++) {
                        String h = hashes.get(hi);
                        queueTexture("paint:" + h, h, assets, texSink);
                    }
                    builder.addGroup(cached.frame);
                    continue;
                }
                OmniConfig cfg = b.payloadAs(FreePaintOmniCellData.class)
                        .map(OmniConfig::fromCellData)
                        .orElse(OmniConfig.DEFAULT);
                List<String> hashes = List.copyOf(cfg.allReferencedHashes());
                long readyMask = 0L;
                for (int hi = 0, hn = hashes.size(); hi < hn; hi++) {
                    String h = hashes.get(hi);
                    queueTexture("paint:" + h, h, assets, texSink);
                    if (assets.hasTexture(h)) readyMask = readyMask * 31L + (hi + 1L);
                }
                long cfgSig = CustomSceneEmitter.omniSignature(cfg);
                String geomId = "hexie:fpo_cfg:" + Long.toHexString(cfgSig) + "_" + facing.ordinal() + "_" + Long.toHexString(readyMask);
                if (emittedSharedProceduralGeomIds.add(geomId) && !assets.hasCompiledGeometry(geomId, 1L)) {
                    builder.addProceduralMesh(CustomSceneEmitter.buildFreePaintOmniMesh(
                            geomId, 1L, 0.0, 0.0, 0.0, facing, cfg, assets::hasTexture));
                }
                long rev = nextRev(gid, (cfgSig * 31L + facing.ordinal() * 19L + readyMask) ^ (stickSig * 131L));
                ActionGroupFrame.GroupKind kind = bodyGid == ActionGroupFrame.ROOT_PARENT
                        ? ActionGroupFrame.GroupKind.STATIC_WORLD : ActionGroupFrame.GroupKind.ATTACHMENT;
                ActionGroupFrame frame = new ActionGroupFrame(
                        gid, bodyGid, kind, rev,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        Optional.empty(),
                        List.of(ModelPartRef.of(geomId, CustomSceneEmitter.defaultOmniFaceTexId(PaintFace.FRONT))),
                        InstanceParams.DEFAULT);
                CachedStaticAttachment entry = cached != null ? cached : new CachedStaticAttachment();
                entry.srcState = b;
                entry.bodyGid = bodyGid;
                entry.assetGen = curAssetGen;
                entry.stickSig = stickSig;
                entry.texHashes = hashes;
                entry.frame = frame;
                staticAttachmentCache.put(gid, entry);
                builder.addGroup(frame);
                continue;
            }

            // 7. FreePlace (seats & KLD29/KLD40 AC units — cached per immutable BlockStateData)
            if (isFreePlaceBlock(b)) {
                long gid = ActionGroupId.forMovingPart(carId, "fpl:" + cKey);
                liveChildren.add(gid);
                CachedStaticAttachment cached = staticAttachmentCache.get(gid);
                if (cached != null && cached.srcState == b && cached.bodyGid == bodyGid && cached.frame != null) {
                    builder.addGroup(cached.frame);
                    continue;
                }
                FreePlaceConfig cfg = resolveFreePlaceConfig(b, path);
                FreePlaceModel model = FreePlaceModel.fromId(cfg.modelId());
                long rev = nextRev(gid, Objects.hash(cfg.modelId(), cfg.yaw(), cfg.pitch(), cfg.roll(),
                        cfg.offsetX(), cfg.offsetY(), cfg.offsetZ()));
                ActionGroupFrame.GroupKind fplKind = bodyGid == ActionGroupFrame.ROOT_PARENT
                        ? ActionGroupFrame.GroupKind.STATIC_WORLD : ActionGroupFrame.GroupKind.ATTACHMENT;
                ActionGroupFrame frame = CustomSceneEmitter.buildFreePlaceFrame(
                        gid, bodyGid, fplKind, rev, cell, cfg,
                        "block:" + model.blockId(), InstanceParams.DEFAULT);
                CachedStaticAttachment entry = cached != null ? cached : new CachedStaticAttachment();
                entry.srcState = b;
                entry.bodyGid = bodyGid;
                entry.frame = frame;
                staticAttachmentCache.put(gid, entry);
                builder.addGroup(frame);
                continue;
            }

            // 8. ModelWorkbench (D3-05: sample 20Hz chaser read-only; cache parsed SceneConfig & static frame!)
            if ("model_workbench".equals(path)) {
                long gid = ActionGroupId.forMovingPart(carId, "wb:" + cKey);
                liveChildren.add(gid);
                long curAssetGen = assets.assetGeneration();
                CachedStaticAttachment cached = staticAttachmentCache.get(gid);
                WorkbenchModels.SceneConfig cfg;
                boolean hasDoor;
                List<String> allTexHashes;
                if (cached != null && cached.srcState == b && cached.assetGen == curAssetGen && cached.wbCfg != null) {
                    cfg = cached.wbCfg;
                    hasDoor = cached.hasDoorNode;
                    allTexHashes = cached.texHashes;
                    if (!hasDoor && cached.bodyGid == bodyGid && cached.frame != null) {
                        for (int hi = 0, hn = allTexHashes.size(); hi < hn; hi++) {
                            String h = allTexHashes.get(hi);
                            queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(h, false), h, assets, texSink);
                            queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(h, true), h, assets, texSink);
                        }
                        builder.addGroup(cached.frame);
                        continue;
                    }
                } else {
                    Optional<ModelWorkbenchCellData> wbOpt = b.payloadAs(ModelWorkbenchCellData.class);
                    cfg = wbOpt.map(WorkbenchModels::fromCellData).orElse(WorkbenchModels.SceneConfig.EMPTY);
                    hasDoor = hasAnyDoorNode(cfg);
                    Set<String> hSet = new java.util.LinkedHashSet<>();
                    for (String h : cfg.referencedAssetHashes()) {
                        hSet.add(h);
                        WorkbenchMeshData mesh = assets.meshForHash(h);
                        if (mesh != null) {
                            hSet.addAll(mesh.referencedTextureHashes());
                        }
                    }
                    allTexHashes = List.copyOf(hSet);
                    CachedStaticAttachment entry = cached != null ? cached : new CachedStaticAttachment();
                    entry.srcState = b;
                    entry.bodyGid = bodyGid;
                    entry.assetGen = curAssetGen;
                    entry.wbCfg = cfg;
                    entry.hasDoorNode = hasDoor;
                    entry.texHashes = allTexHashes;
                    entry.frame = null;
                    staticAttachmentCache.put(gid, entry);
                    cached = entry;
                }
                for (int hi = 0, hn = allTexHashes.size(); hi < hn; hi++) {
                    String h = allTexHashes.get(hi);
                    queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(h, false), h, assets, texSink);
                    queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(h, true), h, assets, texSink);
                }
                float doorProg = 0.0f;
                if (hasDoor) {
                    boolean open = props.containsKey("open")
                            ? "true".equalsIgnoreCase(props.get("open"))
                            : b.payloadAs(ModelWorkbenchCellData.class).map(ModelWorkbenchCellData::doorOpen).orElse(false);
                    doorProg = sampleChaser(gid, open ? 1.0f : 0.0f, partialTick);
                }
                long readyMask = 0L;
                for (int hi = 0, hn = allTexHashes.size(); hi < hn; hi++) {
                    String h = allTexHashes.get(hi);
                    if (assets.hasTexture(h) || assets.meshForHash(h) != null) {
                        readyMask = readyMask * 31L + (hi + 1L);
                    }
                }
                long cfgSig = cfg.renderSignature();
                String geomId;
                long rev;
                if (!hasDoor) {
                    geomId = "hexie:wb_cfg:" + Long.toHexString(cfgSig) + "_" + Long.toHexString(readyMask);
                    rev = nextRev(gid, cfgSig * 31L + readyMask);
                    if (emittedSharedProceduralGeomIds.add(geomId)) {
                        builder.addProceduralMesh(CustomSceneEmitter.buildWorkbenchMesh(
                                geomId, 1L, cfg, 0.0f, assets::meshForHash, assets::hasTexture));
                    }
                } else {
                    long meshSig = cfgSig * 31L
                            + Float.floatToIntBits(doorProg) * 17L
                            + readyMask;
                    rev = nextRev(gid, meshSig);
                    geomId = "hexie:car_wb:" + carKey + ":" + cellUnderscoreKey(cell);
                    if (needsMesh(gid, meshSig)) {
                        builder.addProceduralMesh(CustomSceneEmitter.buildWorkbenchMesh(
                                geomId, rev, cfg, doorProg, assets::meshForHash, assets::hasTexture));
                    }
                }
                ActionGroupFrame.GroupKind wbKind = (!hasDoor && bodyGid == ActionGroupFrame.ROOT_PARENT)
                        ? ActionGroupFrame.GroupKind.STATIC_WORLD : ActionGroupFrame.GroupKind.ATTACHMENT;
                ActionGroupFrame frame = new ActionGroupFrame(
                        gid, bodyGid, wbKind, rev,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        Optional.empty(),
                        List.of(ModelPartRef.of(geomId, "solid")),
                        InstanceParams.DEFAULT);
                if (!hasDoor) {
                    cached.bodyGid = bodyGid;
                    cached.frame = frame;
                }
                builder.addGroup(frame);
                continue;
            }

            // 9. SS7D Head: Dual Rain-Probed Wipers + Side Plates (<= 0002) + Articulating Hook + 3 Plates + Headlights
            if ("ss7d_head".equals(path)) {
                long wiperGid = ActionGroupId.forMovingPart(carId, "wiper:" + cKey);
                liveChildren.add(wiperGid);
                WiperAndPartKinematics.Ss7dWiperController ctrl = ss7dWipers.get(wiperGid);
                float leftDeg = ctrl != null ? ctrl.leftAngleDegrees(partialTick) : 0.0f;
                float rightDeg = ctrl != null ? ctrl.rightAngleDegrees(partialTick) : 0.0f;
                HeadCellData.Ss7dHead ss7d = b.payloadAs(HeadCellData.Ss7dHead.class)
                        .orElse(HeadCellData.Ss7dHead.DEFAULT);
                boolean sidePlates = ss7d.hasSidePlates();
                long wiperSig = (Float.floatToIntBits(leftDeg) * 31L)
                        ^ (Float.floatToIntBits(rightDeg) * 17L)
                        ^ (sidePlates ? 0x100L : 0L) ^ facing.ordinal();
                emitPoseAnimatedPartsCached(builder, wiperGid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        wiperSig, () -> {
                            List<ModelPartRef> headParts = new ArrayList<>(
                                    WiperAndPartKinematics.emitSs7dWiperParts(facing, leftDeg, rightDeg));
                            if (sidePlates) {
                                RenderPose sidePose = SignageSurfaceEmitter.blockFacingPose(new Cell(0, 0, 0), facing);
                                headParts.add(new ModelPartRef(
                                        CouplerRenderEmitter.SS7D_HEAD_SIDE_PLATES, "cutout", sidePose, InstanceParams.DEFAULT));
                            }
                            return headParts;
                        }, InstanceParams.DEFAULT, liveChildren);

                long hookGid = ActionGroupId.forCoupler(carId, "ss7d_hook:" + cKey);
                CoupledPartner cp = bodyGid == ActionGroupFrame.ROOT_PARENT ? null : resolveCoupledPartnerCached(
                        hookGid, carId, bodyPose, cell, path, facing, ctx.composition(), ctx.interpolatedAllPoses(), ctx.partnerCellsLookup());
                couplerCoupledState.put(hookGid, cp != null);
                boolean openKnuckle = !"false".equalsIgnoreCase(props.get("open")) && cp == null;
                float knuckleProg = sampleChaser(hookGid, openKnuckle ? 1.0f : 0.0f, partialTick);
                Vec pivot = rotatedBlockPoint(cell, facing, CouplerRenderEmitter.SS7D_HEAD_ARM_ORIGIN)
                        .add(new Vec(0.0, bodyGid != ActionGroupFrame.ROOT_PARENT ? -carriageFloorOffset : 0.0, 0.0));
                double desiredYaw = facingYawRadians(facing);
                if (cp != null) {
                    Vec dir = cp.partnerContactInMyBody().subtract(pivot);
                    if (Math.hypot(dir.x(), dir.z()) > 1e-6) {
                        desiredYaw = Math.atan2(-dir.x(), -dir.z());
                    }
                }
                double smoothYaw = smoothCouplerYaw(hookGid, desiredYaw, cp != null);
                long hookSig = (Float.floatToIntBits(knuckleProg) * 31L) ^ Double.doubleToLongBits(smoothYaw);
                emitPoseAnimatedPartsCached(builder, hookGid, bodyGid, ActionGroupFrame.GroupKind.COUPLER,
                        RenderPose.rigid(pivot, Quat.rotationY(smoothYaw)),
                        hookSig, () -> CouplerRenderEmitter.emitMovingArm("ss7d_head", knuckleProg, "", 0.0f),
                        InstanceParams.DEFAULT, liveChildren);

                if (!useCachedStaticSignage) {
                    String sid = "chead_" + carKey + "_" + cellUnderscoreKey(cell);
                    long pRev = nextSurfaceRev(sid, Objects.hash(ss7d, facing.ordinal()), liveSurfaces);
                    HeadPlateSurfaceEmitter.emitSs7dNumberPlates(builder, sid, bodyGid, pRev, cell, facing, ss7d);
                }
                continue;
            }

            // 9b. 3D Driving Console Handles + 28m-Culled CTCS2-200H LCD
            if (path.endsWith("_driving_console")) {
                ConsoleKind kind = ConsoleKind.fromBlockPath(path);
                if (kind == ConsoleKind.CRH2A_STANDARD) continue;
                long gid = ActionGroupId.forMovingPart(carId, "cab:" + cKey);
                liveChildren.add(gid);
                HandleState rawHs = handleLookup.forConsole(trainId, carId, cell, b);
                if (rawHs == null) rawHs = HandleState.NEUTRAL;
                HandleState prevHs = prevCabHandles.getOrDefault(gid, rawHs);
                HandleState currHs = currCabHandles.getOrDefault(gid, rawHs);
                HandleState hs = prevHs.lerp(currHs, partialTick);
                long consoleSig = Objects.hash(kind.ordinal(), facing.ordinal(),
                        Float.floatToIntBits((float) hs.crh1Notch()),
                        Float.floatToIntBits((float) hs.crh2PowerNotch()),
                        Float.floatToIntBits((float) hs.crh2BrakeNotch()),
                        Float.floatToIntBits((float) hs.crh2ReverserNotch()),
                        hs.emergency(), hs.automatic());
                emitPoseAnimatedPartsCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        consoleSig, () -> DrivingConsoleVisualEmitter.emitConsoleParts(kind, facing, hs),
                        InstanceParams.DEFAULT, liveChildren);
                // Quantize DMI surface revision to 20 Hz tick state (currHs) instead of sub-tick partialTick
                // so Java2D 800x600 canvas doesn't re-rasterize at 120-240 FPS during acceleration/braking!
                long tickHandleSig = Objects.hash(kind, facing.ordinal(),
                        Math.round(currHs.crh1Notch() * 100.0), Math.round(currHs.crh2PowerNotch() * 100.0),
                        Math.round(currHs.crh2BrakeNotch() * 100.0), Math.round(currHs.crh2ReverserNotch() * 100.0),
                        currHs.emergency(), currHs.automatic());

                Vec worldConsole = bodyPose.transformPoint(new Vec(cell.x() + 0.5, cell.y() + 1.0, cell.z() + 0.5));
                Vec camPos = ctx.cameraPosition();
                if (camPos == null || worldConsole.subtract(camPos).lengthSquared() <= DMI_CULL_RANGE_SQ) {
                    Optional<CabDmiClientState.Entry> dmiOpt = ctx.dmiLookup().apply(trainId);
                    double liveSpeedKmh = Math.round(Math.abs(speedMps) * 3.6 * 2.0) * 0.5;
                    CabDisplayState display;
                    if (bodyGid == ActionGroupFrame.ROOT_PARENT) {
                        display = DrivingConsoleVisualEmitter.staticBenchDisplayState(
                                currHs.automatic(), currHs.power(), currHs.brake());
                    } else {
                        display = dmiOpt
                                .map(e -> new CabDisplayState(
                                        liveSpeedKmh,
                                        e.displayState().lamps(),
                                        e.displayState().dmi()))
                                .orElseGet(() -> CabDisplayState.speedOnly(liveSpeedKmh));
                    }
                    int planRange = dmiOpt.map(CabDmiClientState.Entry::planningRangeM)
                            .orElse(Ctcs2DmiSurface.RANGE_16KM);
                    String surfaceId = "cdmi_" + carKey + "_" + cellUnderscoreKey(cell);
                    DmiState dmi = display.dmi();
                    long dmiRev = nextSurfaceRev(surfaceId, Objects.hash(
                            tickHandleSig, Math.round(display.speedKmh() * 2.0), dmi.mode().ordinal(),
                            dmi.target(), Math.round(dmi.lineLimitKmh() * 10.0),
                            Math.round(dmi.brake() * 100.0), dmi.time(), dmi.kilometerMarker(),
                            dmi.trainNumber(), dmi.stationName(), dmi.compatibilityStatus(),
                            dmi.ctcs().code().ordinal(), dmi.ctcs().targets().hashCode(),
                            dmi.speedReadings(), planRange), liveSurfaces);
                    final CabDisplayState finalDisplay = display;
                    emitCachedSurface(builder, surfaceId, dmiRev, () ->
                            DrivingConsoleVisualEmitter.emitConsoleDmiSurface(
                                    surfaceId, bodyGid, dmiRev, cell, facing, kind, finalDisplay, planRange));
                }
                continue;
            }

            // 10. All Typed Carriage Signage, Electronic PIS (D3-15), CRH2A Head Plates & Curved Markings (D3-07)
            if (useCachedStaticSignage) {
                emitLivePisSignageOnly(carKey, bodyGid, cell, b, path, facing, props, ctx, liveSurfaces, builder);
            } else {
                emitCellSignage(carKey, bodyGid, cell, b, path, facing, props, ctx, liveSurfaces, builder);
            }
        }

        // 10b. Typed Surface Signage Attachments (SignageAttachmentPayload)
        if (!useCachedStaticSignage) {
            for (CarriageAttachmentsMsg.AttachmentEntry att : signageAttachments) {
                SignageAttachmentPayload sap = (SignageAttachmentPayload) att.data().payload();
                emitSignageAttachment(carKey, bodyGid, att.anchorCell(), att.data().attachmentId(), sap, liveSurfaces, builder);
            }
        }

        // 11. Carriage-attached Stickers: WINDOW cutouts first, then surface-projected DECALs onto bodyGid
        //     (cached list keyed by bodyGid + ready decal bitmask -> ZERO per-frame toChannelFSubmission allocs!).
        emitCachedBodyOpenings(parsedAtt, bodyGid, assets, builder);

        // Flush local textures when caller did not supply an external deduplication sink
        if (localTexFallback != null) {
            for (DynamicTextureSpec spec : localTexFallback.values()) {
                builder.addDynamicTexture(spec);
            }
        }

        // Evict stale child groups removed via CELL_PATCH and recycle previous sets (zero steady-frame alloc!)
        Set<Long> prevChildren = childGroupsByCarriage.put(carId, liveChildren);
        if (prevChildren != null) {
            for (Long oldGid : prevChildren) {
                if (!liveChildren.contains(oldGid)) {
                    builder.removeGroup(oldGid);
                    evictChildState(oldGid);
                }
            }
            prevChildren.clear();
            spareLiveChildren = prevChildren;
        }
        Set<String> prevSurfaces = surfaceIdsByCarriage.put(carId, liveSurfaces);
        if (prevSurfaces != null) {
            for (String oldSid : prevSurfaces) {
                if (!liveSurfaces.contains(oldSid)) {
                    surfaceSigs.remove(oldSid);
                    surfaceRevs.remove(oldSid);
                    cachedSurfaces.remove(oldSid);
                }
            }
            prevSurfaces.clear();
            spareLiveSurfaces = prevSurfaces;
        }
    }

    // ==================== Steady-Frame Moving Carriage Caches ====================

    private CachedCarriageAttachments resolveCachedAttachments(
            UUID carId, List<CarriageAttachmentsMsg.AttachmentEntry> raw) {
        CachedCarriageAttachments cached = attachmentsCacheByCarriage.get(carId);
        if (cached != null && cached.sourceAttachments == raw) {
            return cached;
        }
        if (raw == null || raw.isEmpty()) {
            CachedCarriageAttachments empty = new CachedCarriageAttachments(
                    raw, List.of(), List.of(), List.of(), List.of(), Set.of(), Double.NaN);
            attachmentsCacheByCarriage.put(carId, empty);
            return empty;
        }
        List<StickerEntry> carWindows = null;
        List<StickerEntry> carDecals = null;
        List<CarriageAttachmentsMsg.AttachmentEntry> signageAttachments = null;
        List<BogeyAttachmentPayload> attachedBogeys = null;
        Set<Cell> stickeredCells = null;
        for (int i = 0, n = raw.size(); i < n; i++) {
            CarriageAttachmentsMsg.AttachmentEntry att = raw.get(i);
            if (att == null || att.data() == null) continue;
            if (att.data().payload() instanceof StickerAttachmentPayload sp) {
                StickerEntry se = StickerEntry.fromAttachmentPayload(sp);
                if (att.anchorCell() != null && !att.anchorCell().equals(se.anchorCell())) {
                    se = se.withAnchorCell(att.anchorCell());
                }
                if (se.mode() == StickerMode.WINDOW) {
                    if (carWindows == null) carWindows = new ArrayList<>(4);
                    carWindows.add(se);
                    if (stickeredCells == null) stickeredCells = new HashSet<>(8);
                    stickeredCells.addAll(se.affectedCells());
                } else if (se.mode() == StickerMode.DECAL && se.decal().hasImage()) {
                    if (carDecals == null) carDecals = new ArrayList<>(4);
                    carDecals.add(se);
                    if (stickeredCells == null) stickeredCells = new HashSet<>(8);
                    stickeredCells.addAll(se.affectedCells());
                }
            } else if (att.data().payload() instanceof SignageAttachmentPayload) {
                if (signageAttachments == null) signageAttachments = new ArrayList<>(4);
                signageAttachments.add(att);
            } else if (att.data().payload() instanceof BogeyAttachmentPayload bp) {
                if (attachedBogeys == null) attachedBogeys = new ArrayList<>(2);
                Cell anchor = att.anchorCell() != null ? att.anchorCell() : bp.anchorCell();
                attachedBogeys.add(anchor.equals(bp.anchorCell()) ? bp : bp.withAnchorCell(anchor));
            }
        }
        double bogeyFloorOff = (attachedBogeys != null && !attachedBogeys.isEmpty()
                && attachedBogeys.get(0) != null && attachedBogeys.get(0).bogey() != null)
                ? attachedBogeys.get(0).bogey().floorHeightOffset()
                : Double.NaN;
        CachedCarriageAttachments built = new CachedCarriageAttachments(
                raw,
                carWindows == null ? List.of() : List.copyOf(carWindows),
                carDecals == null ? List.of() : List.copyOf(carDecals),
                signageAttachments == null ? List.of() : List.copyOf(signageAttachments),
                attachedBogeys == null ? List.of() : List.copyOf(attachedBogeys),
                stickeredCells == null ? Set.of() : Set.copyOf(stickeredCells),
                bogeyFloorOff);
        attachmentsCacheByCarriage.put(carId, built);
        return built;
    }

    private static void emitCachedBodyOpenings(
            CachedCarriageAttachments att, long bodyGid, AssetAvailability assets, RenderSubmission.Builder builder) {
        if (att.carWindows.isEmpty() && att.carDecals.isEmpty()) return;
        long assetGen = assets.assetGeneration();
        long readyMask = 0L;
        if (!att.carDecals.isEmpty()) {
            for (int i = 0, n = att.carDecals.size(); i < n; i++) {
                if (assets.hasTexture(att.carDecals.get(i).decal().imageHash())) {
                    readyMask = readyMask * 31L + (i + 1L);
                }
            }
        }
        List<OpeningCutoutSubmission> cached = att.cachedBodyOpenings;
        if (att.cachedOpeningsBodyGid != bodyGid
                || att.cachedOpeningsAssetGen != assetGen
                || att.cachedOpeningsReadyMask != readyMask) {
            List<OpeningCutoutSubmission> built = new ArrayList<>(att.carWindows.size() + att.carDecals.size());
            long seq = 1L;
            for (int i = 0, n = att.carWindows.size(); i < n; i++) {
                built.add(att.carWindows.get(i).toChannelFSubmission(bodyGid, seq++, false));
            }
            for (int i = 0, n = att.carDecals.size(); i < n; i++) {
                StickerEntry se = att.carDecals.get(i);
                if (assets.hasTexture(se.decal().imageHash())) {
                    built.add(se.toChannelFSubmission(bodyGid, seq++, false));
                }
            }
            cached = built.isEmpty() ? List.of() : List.copyOf(built);
            att.cachedBodyOpenings = cached;
            att.cachedOpeningsBodyGid = bodyGid;
            att.cachedOpeningsAssetGen = assetGen;
            att.cachedOpeningsReadyMask = readyMask;
        }
        for (int i = 0, n = cached.size(); i < n; i++) {
            builder.addOpening(cached.get(i));
        }
    }

    private CachedCarriageRigidBundle resolveOrBuildRigidBundle(
            UUID carId,
            String carKey,
            long bodyGid,
            Map<Cell, BlockStateData> cellsRef,
            List<CarriageAttachmentsMsg.AttachmentEntry> attachmentsRef,
            DynamicCellIndex cellIndex,
            CachedCarriageAttachments parsedAtt,
            double carriageFloorOffset,
            AssetAvailability assets,
            RenderSubmission.Builder builder) {
        long curAssetGen = assets.assetGeneration();
        CachedCarriageRigidBundle cached = rigidBundleByCarriage.get(carId);
        if (cached != null
                && cached.cellsRef == cellsRef
                && cached.attachmentsRef == attachmentsRef
                && cached.bodyGid == bodyGid
                && cached.assetGen == curAssetGen
                && Double.compare(cached.floorOffset, carriageFloorOffset) == 0) {
            return cached;
        }

        List<ModelPartRef> rigidParts = new ArrayList<>(32);
        long rigidSig = 17L;
        boolean needBaseDef = false, needRoofDef = false, needOmniDef = false;
        Set<String> paintHashSet = null;
        Set<String> wbHashSet = null;
        List<ModelPartRef> stickeredFpParts = null;
        Set<Cell> stickeredFpCellSet = null;
        long stickeredFpSig = 23L;
        List<DynamicCellEntry> nonRigid = new ArrayList<>(12);

        // 1. Attached bogey bolsters
        for (int i = 0, n = parsedAtt.attachedBogeys.size(); i < n; i++) {
            BogeyAttachmentPayload bp = parsedAtt.attachedBogeys.get(i);
            Cell cell = bp.anchorCell();
            BogeyCellData data = bp.bogey();
            String bogeyId = data.bogeyTypeId().isBlank() ? "hexie:cw2" : data.bogeyTypeId();
            boolean xAxis = bp.xAxis();
            BlockStateData synthetic = BogeySupportResolver.effectiveAttachedBogeyState(data, xAxis, null);
            String baseGeom = CarriageRenderEmitter.blockStateGeometryId(synthetic);
            BogeyRenderEmitter.BogeyTopPlacement tp = BogeyRenderEmitter.computeTopPlacement(
                    bogeyId, data.floorHeight(), data.longitudinal(), false, xAxis, true, data.reversed());
            RenderPose bolsterPose = buildBolsterLocalPose(tp, xAxis);
            RenderPose cellPose = RenderPose.translated(cell.x(), cell.y(), cell.z()).compose(bolsterPose);
            rigidParts.add(ModelPartRef.of(baseGeom + BOGEY_BOLSTER_SUFFIX, "cutout", cellPose));
            rigidSig = rigidSig * 31L + Objects.hash(cell, baseGeom, bogeyId, data.floorHeight(), data.longitudinal(), data.reversed(), xAxis);
        }

        List<DynamicCellEntry> dynamicCells = cellIndex.dynamicCells();
        Set<Cell> stickeredCells = parsedAtt.stickeredCells;
        for (int di = 0, dn = dynamicCells.size(); di < dn; di++) {
            DynamicCellEntry dce = dynamicCells.get(di);
            Cell cell = dce.cell();
            BlockStateData b = dce.state();
            Map<String, String> props = b.properties();
            String cKey = dce.cellKey();

            if (isStandaloneBogeyBlock(b)) {
                BogeyCellData data = b.payloadAs(BogeyCellData.class).orElse(null);
                String bogeyId = (data != null && !data.bogeyTypeId().isBlank())
                        ? data.bogeyTypeId()
                        : BogeyRenderEmitter.normalizeKey(b.blockId().path());
                int floorHeight = data != null ? data.floorHeight() : BogeyTuning.DEFAULT_HEIGHT;
                int longitudinal = data != null ? data.longitudinal() : 0;
                boolean reversed = data != null && data.reversed();
                boolean xAxis = "x".equalsIgnoreCase(props.get("axis"));
                boolean headMounted = "true".equalsIgnoreCase(props.get("head_mounted"))
                        || (data != null && data.headMounted());
                BogeyRenderEmitter.BogeyTopPlacement tp = BogeyRenderEmitter.computeTopPlacement(
                        bogeyId, floorHeight, longitudinal, headMounted, xAxis, true, reversed);
                String baseGeom = CarriageRenderEmitter.blockStateGeometryId(b);
                RenderPose cellShift = RenderPose.translated(cell.x(), cell.y(), cell.z());
                rigidParts.add(ModelPartRef.of(baseGeom + BOGEY_BOLSTER_SUFFIX, "cutout",
                        cellShift.compose(buildBolsterLocalPose(tp, xAxis))));
                if (tp.showFloor()) {
                    Vec fo = tp.floorOffset();
                    rigidParts.add(ModelPartRef.of(baseGeom + BOGEY_FLOOR_SUFFIX, "cutout",
                            RenderPose.translated(cell.x() + fo.x(), cell.y() + fo.y(), cell.z() + fo.z())));
                }
                rigidSig = rigidSig * 31L + Objects.hash(cell, baseGeom, bogeyId, floorHeight, longitudinal, reversed, xAxis, headMounted);
                continue;
            }

            String path = b.blockId().path();
            Face facing = dce.facing();

            if ("pantograph".equals(path)) {
                boolean open = "true".equalsIgnoreCase(props.get("open"));
                String half = props.getOrDefault("half", "bottom");
                boolean powered = "true".equalsIgnoreCase(props.get("powered"));
                boolean waterlogged = "true".equalsIgnoreCase(props.get("waterlogged"));
                String stateKey = "blockstate:hexie:pantograph[facing=" + facing.name().toLowerCase(Locale.ROOT)
                        + ",half=" + half + ",open=" + open
                        + ",powered=" + powered + ",waterlogged=" + waterlogged + "]";
                rigidParts.add(ModelPartRef.of(stateKey, "cutout", RenderPose.translated(cell.x(), cell.y(), cell.z())));
                rigidSig = rigidSig * 31L + Objects.hash(cell, stateKey);
                continue;
            }

            if (isFreePlaceBlock(b)) {
                FreePlaceConfig cfg = resolveFreePlaceConfig(b, path);
                FreePlaceModel model = FreePlaceModel.fromId(cfg.modelId());
                RenderPose fpPose = CustomSceneEmitter.computeFreePlacePose(cell, cfg);
                rigidParts.add(ModelPartRef.of("block:" + model.blockId(), "atlas:blocks", fpPose));
                rigidSig = rigidSig * 31L + Objects.hash(cell, cfg.modelId(), cfg.yaw(), cfg.pitch(), cfg.roll(),
                        cfg.offsetX(), cfg.offsetY(), cfg.offsetZ());
                continue;
            }

            if ("free_paint_panel".equals(path)) {
                needBaseDef = true;
                PanelConfig cfg = b.payloadAs(FreePaintPanelCellData.class)
                        .map(PanelConfig::fromCellData)
                        .orElse(PanelConfig.DEFAULT);
                long readyMask = 0L;
                int hIdx = 0;
                for (String h : cfg.allReferencedHashes()) {
                    if (paintHashSet == null) paintHashSet = new java.util.LinkedHashSet<>();
                    paintHashSet.add(h);
                    if (assets.hasTexture(h)) readyMask = readyMask * 31L + (hIdx + 1L);
                    hIdx++;
                }
                long cfgSig = cfg.renderSignature();
                String geomId = "hexie:fpp_cfg:" + Long.toHexString(cfgSig) + "_" + facing.ordinal() + "_" + Long.toHexString(readyMask);
                if (emittedSharedProceduralGeomIds.add(geomId) && !assets.hasCompiledGeometry(geomId, 1L)) {
                    builder.addProceduralMesh(CustomSceneEmitter.buildFreePaintPanelMesh(
                            geomId, 1L, 0.0, 0.0, 0.0, facing, cfg, assets::hasTexture));
                }
                ModelPartRef part = ModelPartRef.of(geomId, CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()));
                long partSig = cfgSig * 31L + facing.ordinal() * 17L + readyMask ^ cell.hashCode();
                if (!stickeredCells.isEmpty() && stickeredCells.contains(cell)) {
                    if (stickeredFpParts == null) stickeredFpParts = new ArrayList<>(8);
                    if (stickeredFpCellSet == null) stickeredFpCellSet = new HashSet<>(8);
                    stickeredFpParts.add(part);
                    stickeredFpCellSet.add(cell);
                    stickeredFpSig = stickeredFpSig * 31L + partSig;
                } else {
                    rigidParts.add(part);
                    rigidSig = rigidSig * 31L + partSig;
                }
                continue;
            }

            if ("free_paint_roof".equals(path)) {
                needBaseDef = true;
                needRoofDef = true;
                RoofConfig cfg = b.payloadAs(FreePaintRoofCellData.class)
                        .map(RoofConfig::fromCellData)
                        .orElse(RoofConfig.DEFAULT);
                boolean acOpen = "true".equalsIgnoreCase(props.get("open"));
                long readyMask = 0L;
                int hIdx = 0;
                for (String h : cfg.allReferencedHashes()) {
                    if (paintHashSet == null) paintHashSet = new java.util.LinkedHashSet<>();
                    paintHashSet.add(h);
                    if (assets.hasTexture(h)) readyMask = readyMask * 31L + (hIdx + 1L);
                    hIdx++;
                }
                long cfgSig = CustomSceneEmitter.roofSignature(cfg);
                String geomId = "hexie:fpr_cfg:" + Long.toHexString(cfgSig) + "_" + facing.ordinal()
                        + "_" + (acOpen ? 1 : 0) + "_" + Long.toHexString(readyMask);
                if (emittedSharedProceduralGeomIds.add(geomId) && !assets.hasCompiledGeometry(geomId, 1L)) {
                    builder.addProceduralMesh(CustomSceneEmitter.buildFreePaintRoofMesh(
                            geomId, 1L, facing, cfg, acOpen, assets::hasTexture));
                }
                ModelPartRef part = ModelPartRef.of(geomId, "solid", RenderPose.translated(cell.x(), cell.y(), cell.z()));
                long partSig = cfgSig * 31L + facing.ordinal() * 13L + (acOpen ? 1L : 0L) + readyMask ^ cell.hashCode();
                if (!stickeredCells.isEmpty() && stickeredCells.contains(cell)) {
                    if (stickeredFpParts == null) stickeredFpParts = new ArrayList<>(8);
                    if (stickeredFpCellSet == null) stickeredFpCellSet = new HashSet<>(8);
                    stickeredFpParts.add(part);
                    stickeredFpCellSet.add(cell);
                    stickeredFpSig = stickeredFpSig * 31L + partSig;
                } else {
                    rigidParts.add(part);
                    rigidSig = rigidSig * 31L + partSig;
                }
                continue;
            }

            if ("free_paint_omni".equals(path)) {
                needBaseDef = true;
                needOmniDef = true;
                OmniConfig cfg = b.payloadAs(FreePaintOmniCellData.class)
                        .map(OmniConfig::fromCellData)
                        .orElse(OmniConfig.DEFAULT);
                long readyMask = 0L;
                int hIdx = 0;
                for (String h : cfg.allReferencedHashes()) {
                    if (paintHashSet == null) paintHashSet = new java.util.LinkedHashSet<>();
                    paintHashSet.add(h);
                    if (assets.hasTexture(h)) readyMask = readyMask * 31L + (hIdx + 1L);
                    hIdx++;
                }
                long cfgSig = CustomSceneEmitter.omniSignature(cfg);
                String geomId = "hexie:fpo_cfg:" + Long.toHexString(cfgSig) + "_" + facing.ordinal() + "_" + Long.toHexString(readyMask);
                if (emittedSharedProceduralGeomIds.add(geomId) && !assets.hasCompiledGeometry(geomId, 1L)) {
                    builder.addProceduralMesh(CustomSceneEmitter.buildFreePaintOmniMesh(
                            geomId, 1L, 0.0, 0.0, 0.0, facing, cfg, assets::hasTexture));
                }
                ModelPartRef part = ModelPartRef.of(geomId, CustomSceneEmitter.defaultOmniFaceTexId(PaintFace.FRONT),
                        RenderPose.translated(cell.x(), cell.y(), cell.z()));
                long partSig = cfgSig * 31L + facing.ordinal() * 19L + readyMask ^ cell.hashCode();
                if (!stickeredCells.isEmpty() && stickeredCells.contains(cell)) {
                    if (stickeredFpParts == null) stickeredFpParts = new ArrayList<>(8);
                    if (stickeredFpCellSet == null) stickeredFpCellSet = new HashSet<>(8);
                    stickeredFpParts.add(part);
                    stickeredFpCellSet.add(cell);
                    stickeredFpSig = stickeredFpSig * 31L + partSig;
                } else {
                    rigidParts.add(part);
                    rigidSig = rigidSig * 31L + partSig;
                }
                continue;
            }

            if ("model_workbench".equals(path)) {
                Optional<ModelWorkbenchCellData> wbOpt = b.payloadAs(ModelWorkbenchCellData.class);
                WorkbenchModels.SceneConfig cfg = wbOpt.map(WorkbenchModels::fromCellData)
                        .orElse(WorkbenchModels.SceneConfig.EMPTY);
                if (!hasAnyDoorNode(cfg)) {
                    Set<String> localHashes = new java.util.LinkedHashSet<>();
                    for (String h : cfg.referencedAssetHashes()) {
                        localHashes.add(h);
                        if (wbHashSet == null) wbHashSet = new java.util.LinkedHashSet<>();
                        wbHashSet.add(h);
                        WorkbenchMeshData mesh = assets.meshForHash(h);
                        if (mesh != null) {
                            localHashes.addAll(mesh.referencedTextureHashes());
                            wbHashSet.addAll(mesh.referencedTextureHashes());
                        }
                    }
                    long readyMask = 0L;
                    int hIdx = 0;
                    for (String h : localHashes) {
                        if (assets.hasTexture(h) || assets.meshForHash(h) != null) {
                            readyMask = readyMask * 31L + (hIdx + 1L);
                        }
                        hIdx++;
                    }
                    long cfgSig = cfg.renderSignature();
                    String geomId = "hexie:wb_cfg:" + Long.toHexString(cfgSig) + "_" + Long.toHexString(readyMask);
                    if (emittedSharedProceduralGeomIds.add(geomId) && !assets.hasCompiledGeometry(geomId, 1L)) {
                        builder.addProceduralMesh(CustomSceneEmitter.buildWorkbenchMesh(
                                geomId, 1L, cfg, 0.0f, assets::meshForHash, assets::hasTexture));
                    }
                    rigidParts.add(ModelPartRef.of(geomId, "solid", RenderPose.translated(cell.x(), cell.y(), cell.z())));
                    rigidSig = rigidSig * 31L + (cfgSig * 31L + readyMask) ^ cell.hashCode();
                    continue;
                }
                nonRigid.add(dce);
                continue;
            }

            // Standalone couplers: merge static base into rigid_attach while moving arm/covers stay in nonRigid!
            if (isStandaloneCouplerPath(path)) {
                String modelId = defaultCouplerModelId(path);
                List<ModelPartRef> baseParts = CouplerRenderEmitter.emitAttachedBase(modelId, facing);
                if (!baseParts.isEmpty()) {
                    RenderPose baseShift = RenderPose.translated(cell.x(), cell.y() - carriageFloorOffset, cell.z());
                    for (int pi = 0, pn = baseParts.size(); pi < pn; pi++) {
                        ModelPartRef bp = baseParts.get(pi);
                        RenderPose posed = bp.localPose().equals(RenderPose.IDENTITY)
                                ? baseShift : baseShift.compose(bp.localPose());
                        rigidParts.add(new ModelPartRef(bp.geometryId(), bp.materialId(), posed, bp.params()));
                    }
                    rigidSig = rigidSig * 31L + Objects.hash(cell, "cbase", modelId, facing.ordinal(), carriageFloorOffset);
                }
                nonRigid.add(dce);
                continue;
            }

            // Keep ONLY genuinely dynamic/animated/live-PIS cells in nonRigid!
            if (isCustomRenderedDoorPath(path)
                    || isObjEndFacePath(path)
                    || EndFaceDeformEmitter.isSupportedEndFace(path)
                    || "crh1a_head".equals(path)
                    || "cr200j_front".equals(path)
                    || "ss7d_head".equals(path)
                    || path.endsWith("_driving_console")
                    || isLivePisCell(path, props)) {
                nonRigid.add(dce);
            }
        }

        long rigidGid = ActionGroupId.forMovingPart(carId, "rigid_attach");
        ActionGroupFrame rigidFrame = null;
        if (!rigidParts.isEmpty()) {
            long rigidRev = nextRev(rigidGid, rigidSig ^ (rigidParts.size() * 0x9E3779B97F4A7C15L));
            rigidFrame = new ActionGroupFrame(
                    rigidGid, bodyGid, ActionGroupFrame.GroupKind.ATTACHMENT, rigidRev,
                    RenderPose.IDENTITY, Optional.empty(), List.copyOf(rigidParts), InstanceParams.DEFAULT);
        }

        long stickeredPaintGid = ActionGroupId.forMovingPart(carId, "stickered_paint");
        ActionGroupFrame stickeredPaintFrame = null;
        List<OpeningCutoutSubmission> stickeredPaintOpenings = List.of();
        if (stickeredFpParts != null && !stickeredFpParts.isEmpty() && stickeredFpCellSet != null) {
            List<OpeningCutoutSubmission> spOps = new ArrayList<>(4);
            long seq = 1L;
            List<StickerEntry> carWins = parsedAtt.carWindows;
            for (int wi = 0, wn = carWins.size(); wi < wn; wi++) {
                StickerEntry se = carWins.get(wi);
                if (intersectsCellSet(se.affectedCells(), stickeredFpCellSet)) {
                    spOps.add(se.toChannelFSubmission(stickeredPaintGid, seq++, false));
                    stickeredFpSig = stickeredFpSig * 31L + se.id().hashCode() * 17L + se.revision();
                }
            }
            List<StickerEntry> carDecs = parsedAtt.carDecals;
            for (int di = 0, dn = carDecs.size(); di < dn; di++) {
                StickerEntry se = carDecs.get(di);
                if (assets.hasTexture(se.decal().imageHash())
                        && intersectsCellSet(se.affectedCells(), stickeredFpCellSet)) {
                    spOps.add(se.toChannelFSubmission(stickeredPaintGid, seq++, false));
                    stickeredFpSig = stickeredFpSig * 31L + se.id().hashCode() * 19L + se.revision();
                }
            }
            stickeredPaintOpenings = spOps.isEmpty() ? List.of() : List.copyOf(spOps);
            long spRev = nextRev(stickeredPaintGid, stickeredFpSig ^ (stickeredFpParts.size() * 0x517CC1B727220A95L));
            stickeredPaintFrame = new ActionGroupFrame(
                    stickeredPaintGid, bodyGid, ActionGroupFrame.GroupKind.ATTACHMENT, spRev,
                    RenderPose.IDENTITY, Optional.empty(), List.copyOf(stickeredFpParts), InstanceParams.DEFAULT);
        }

        CachedCarriageRigidBundle built = new CachedCarriageRigidBundle(
                cellsRef, attachmentsRef, bodyGid, curAssetGen, carriageFloorOffset,
                rigidGid, rigidFrame, stickeredPaintGid, stickeredPaintFrame, stickeredPaintOpenings,
                needBaseDef, needRoofDef, needOmniDef,
                paintHashSet == null ? List.of() : List.copyOf(paintHashSet),
                wbHashSet == null ? List.of() : List.copyOf(wbHashSet),
                nonRigid.isEmpty() ? List.of() : List.copyOf(nonRigid));
        rigidBundleByCarriage.put(carId, built);
        return built;
    }

    private static boolean intersectsCellSet(Set<Cell> affected, Set<Cell> target) {
        if (affected == null || affected.isEmpty() || target == null || target.isEmpty()) return false;
        for (Cell c : affected) {
            if (target.contains(c)) return true;
        }
        return false;
    }

    private static RenderPose buildBolsterLocalPose(BogeyRenderEmitter.BogeyTopPlacement tp, boolean xAxis) {
        Vec bo = tp.bolsterOffset();
        if (tp.mirrorAlongAxis()) {
            if (xAxis) {
                return RenderPose.mirrored(new Vec(1.0 + bo.x(), bo.y(), bo.z()), Quat.IDENTITY, true, false, false);
            }
            return RenderPose.mirrored(new Vec(bo.x(), bo.y(), 1.0 + bo.z()), Quat.IDENTITY, false, false, true);
        }
        return RenderPose.translated(bo.x(), bo.y(), bo.z());
    }

    private static boolean isLivePisCell(String path, Map<String, String> props) {
        if (path.contains("electronic_signage") || path.contains("carriage_number_display")) return true;
        String displays = props.get("displays");
        return displays != null && !displays.isBlank() && !"none".equalsIgnoreCase(displays);
    }

    private CachedCarriageStaticSignage resolveOrBuildStaticSignage(
            UUID carId,
            String carKey,
            long bodyGid,
            Map<Cell, BlockStateData> cellsRef,
            List<CarriageAttachmentsMsg.AttachmentEntry> attachmentsRef,
            DynamicCellIndex cellIndex,
            List<CarriageAttachmentsMsg.AttachmentEntry> signageAttachments,
            PartTriangleSource triangleSource) {
        CachedCarriageStaticSignage cached = staticSignageByCarriage.get(carId);
        if (cached != null
                && cached.cellsRef == cellsRef
                && cached.attachmentsRef == attachmentsRef
                && cached.bodyGid == bodyGid) {
            return cached;
        }
        RenderSubmission.Builder temp = RenderSubmission.builder("static_sign_cache", 0L, 0.0f);
        Set<String> keys = new java.util.LinkedHashSet<>();
        List<DynamicCellEntry> dynamicCells = cellIndex.dynamicCells();
        for (int di = 0, dn = dynamicCells.size(); di < dn; di++) {
            DynamicCellEntry dce = dynamicCells.get(di);
            Cell cell = dce.cell();
            BlockStateData b = dce.state();
            if (isStandaloneBogeyBlock(b)) continue;
            String path = b.blockId().path();
            Face facing = dce.facing();
            Map<String, String> props = b.properties();
            String cellId = carKey + "_" + cellUnderscoreKey(cell);

            if (EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)) {
                CouplerCellData.EndFace25gMarkingsData markings = b.payloadAs(CouplerCellData.class)
                        .flatMap(CouplerCellData::endFace25g)
                        .orElse(CouplerCellData.EndFace25gMarkingsData.DEFAULT);
                String sid = "cef25_" + cellId;
                long mRev = nextSurfaceRev(sid, Objects.hash(markings, facing.ordinal()), keys);
                HeadPlateSurfaceEmitter.emitCarriage25gEndFace(temp, sid, bodyGid, mRev, cell, facing, markings);
                continue;
            }
            if ("ss7d_head".equals(path)) {
                HeadCellData.Ss7dHead ss7d = b.payloadAs(HeadCellData.Ss7dHead.class).orElse(HeadCellData.Ss7dHead.DEFAULT);
                String sid = "chead_" + cellId;
                long pRev = nextSurfaceRev(sid, Objects.hash(ss7d, facing.ordinal()), keys);
                HeadPlateSurfaceEmitter.emitSs7dNumberPlates(temp, sid, bodyGid, pRev, cell, facing, ss7d);
                continue;
            }
            if ("crh2a_head".equals(path) || "crh2a_physical_head".equals(path)) {
                Optional<HeadCellData.Crh2Head> crh2Opt = b.payloadAs(HeadCellData.Crh2Head.class);
                if (crh2Opt.isPresent() && !crh2Opt.get().number().isBlank()) {
                    String sid = "chead_" + cellId;
                    long rev = nextSurfaceRev(sid, Objects.hash(path, crh2Opt.get().number(), facing.ordinal()), keys);
                    HeadPlateSurfaceEmitter.emitCrh2aHeadNumber(temp, sid, bodyGid, rev, cell, facing, crh2Opt.get());
                }
                continue;
            }
            if (path.contains("electronic_signage") || path.contains("carriage_number_display")) {
                continue;
            }
            Optional<SignageCellData.LacqueredBoard> lbOpt = b.payloadAs(SignageCellData.LacqueredBoard.class);
            if (lbOpt.isPresent() || "laquered_board_block".equals(path) || "laquered_board".equals(path) || path.contains("lacquered_board")) {
                SignageCellData.LacqueredBoard lb = lbOpt.orElse(SignageCellData.LacqueredBoard.DEFAULT);
                String sid = "clb_" + cellId;
                long rev = nextSurfaceRev(sid, Objects.hash(lb, facing.ordinal()), keys);
                emitCachedSurface(temp, sid, rev, () ->
                        SignageSurfaceEmitter.buildLacqueredBoardSurface(sid, bodyGid, rev, cell, facing, lb));
                continue;
            }
            Optional<SignageCellData.CarriageTypeSign> ctsOpt = b.payloadAs(SignageCellData.CarriageTypeSign.class);
            if (ctsOpt.isPresent() || "train_bottom_panel_block".equals(path) || path.contains("carriage_type_sign")) {
                SignageCellData.CarriageTypeSign cts = ctsOpt.orElse(SignageCellData.CarriageTypeSign.DEFAULT);
                boolean mirror = "true".equalsIgnoreCase(props.get("open")) || "true".equalsIgnoreCase(props.get("mirror"));
                String sid = "cts_" + cellId;
                long rev = nextSurfaceRev(sid, Objects.hash(cts, mirror, facing.ordinal()), keys);
                emitCachedSurface(temp, sid, rev, () ->
                        SignageSurfaceEmitter.buildCarriageTypeSignSurface(sid, bodyGid, rev, cell, facing, mirror, cts));
                continue;
            }
            Optional<SignageCellData.CarriageNoSign> cnoOpt = b.payloadAs(SignageCellData.CarriageNoSign.class);
            if (cnoOpt.isPresent() || "train_no_block".equals(path) || path.contains("carriage_no_sign")) {
                SignageCellData.CarriageNoSign cno = cnoOpt.orElse(SignageCellData.CarriageNoSign.DEFAULT);
                String sid = "cno_" + cellId;
                long rev = nextSurfaceRev(sid, Objects.hash(cno, facing.ordinal()), keys);
                emitCachedSurface(temp, sid, rev, () ->
                        SignageSurfaceEmitter.buildCarriageNoSignSurface(sid, bodyGid, rev, cell, facing, cno));
                continue;
            }
            Optional<SignageCellData.TrainSpeedSign> tspOpt = b.payloadAs(SignageCellData.TrainSpeedSign.class);
            if (tspOpt.isPresent() || "train_speed_block".equals(path) || path.contains("speed_sign")) {
                SignageCellData.TrainSpeedSign tsp = tspOpt.orElse(SignageCellData.TrainSpeedSign.DEFAULT);
                SlabTypes slabType = SlabTypes.fromName(props.get("type"), SlabTypes.S25B);
                boolean upperHeight = slabType.usesUpperSpeedSignHeight();
                String sid = "csp_" + cellId;
                long rev = nextSurfaceRev(sid, Objects.hash(tsp, upperHeight, facing.ordinal()), keys);
                emitCachedSurface(temp, sid, rev, () ->
                        SignageSurfaceEmitter.buildTrainSpeedSignSurface(sid, bodyGid, rev, cell, facing, upperHeight, tsp));
                continue;
            }
            Optional<SignageCellData.GroundStationSign> gssOpt = b.payloadAs(SignageCellData.GroundStationSign.class);
            if (gssOpt.isPresent() || "ground_station_sign".equals(path)) {
                if (!props.containsKey("part") || Integer.toString(GroundStationSignService.ROOT_PART_INDEX).equals(props.get("part"))) {
                    SignageCellData.GroundStationSign gss = gssOpt.orElse(SignageCellData.GroundStationSign.DEFAULT);
                    GroundStationSignService.SignContent content = GroundStationSignService.SignContent.fromFields(
                            gss.fields().toArray(new String[0]), gss.fontStyle());
                    String prefix = "cgss_" + carKey;
                    long rev = nextSurfaceRev(prefix + "_" + cellUnderscoreKey(cell), Objects.hash(gss, facing.ordinal()), keys);
                    GroundStationSignService.emitSurfaces(temp, prefix, bodyGid, rev, cell, facing, content);
                }
                continue;
            }
            Optional<SignageCellData.VehicleMarkingPanel> vmpOpt = b.payloadAs(SignageCellData.VehicleMarkingPanel.class);
            if (vmpOpt.isPresent()) {
                if (props.containsKey("part") && !"0".equals(props.get("part"))) continue;
                SignageCellData.VehicleMarkingPanel vmp = vmpOpt.get();
                if (!vmp.hasMarkings()) continue;
                boolean rightHinge = "right".equalsIgnoreCase(props.get("hinge"));
                PanelMarkingProfile profile = PanelMarkingProfile.inferFromModelName(path);
                AABB area = resolveMarkingBounds(path, rightHinge);
                int slots = PanelAttachmentPicker.markingSlots(area);
                String sid = "cmrk_" + cellId;
                long rev = nextSurfaceRev(sid, Objects.hash(vmp, facing.ordinal(), rightHinge, area, slots, profile), keys);
                emitCachedSurface(temp, sid, rev, () -> {
                    String modelId = CarriageRenderEmitter.blockStateGeometryId(b);
                    return SignageSurfaceEmitter.buildVehicleMarkingSurface(
                            sid, bodyGid, rev, SignageSurfaceEmitter.blockFacingPose(cell, facing),
                            area, slots, profile, vmp, triangleSource, modelId, "cutout");
                });
            }
        }
        for (int i = 0, n = signageAttachments.size(); i < n; i++) {
            CarriageAttachmentsMsg.AttachmentEntry att = signageAttachments.get(i);
            SignageAttachmentPayload sap = (SignageAttachmentPayload) att.data().payload();
            emitSignageAttachment(carKey, bodyGid, att.anchorCell(), att.data().attachmentId(), sap, keys, temp);
        }
        List<VectorTextSurface> surfs = temp.build().vectorTextSurfaces();
        CachedCarriageStaticSignage built = new CachedCarriageStaticSignage(
                cellsRef, attachmentsRef, bodyGid,
                surfs.isEmpty() ? List.of() : List.copyOf(surfs),
                keys.isEmpty() ? List.of() : List.copyOf(keys));
        staticSignageByCarriage.put(carId, built);
        return built;
    }

    private void emitLivePisSignageOnly(
            String carKey,
            long bodyGid,
            Cell cell,
            BlockStateData b,
            String path,
            Face facing,
            Map<String, String> props,
            CarriageEmitContext ctx,
            Set<String> liveSurfaces,
            RenderSubmission.Builder builder) {
        String displaysProp = props.getOrDefault("displays", "none");
        PanelDisplayLayout mount = PanelDisplayLayout.fromName(displaysProp);
        boolean mountedDisplay = mount != PanelDisplayLayout.NONE
                || (!"none".equalsIgnoreCase(displaysProp) && !displaysProp.isBlank());
        boolean standaloneDisplay = path.contains("electronic_signage") || path.contains("carriage_number_display");
        if (!standaloneDisplay && !mountedDisplay) return;
        if (props.containsKey("part") && !"0".equals(props.get("part"))) return;

        String cellId = carKey + "_" + cellUnderscoreKey(cell);
        Optional<SignageCellData.PassengerPanel> ppOpt = b.payloadAs(SignageCellData.PassengerPanel.class);
        Optional<SignageCellData.VehicleMarkingPanel> vmpOpt = b.payloadAs(SignageCellData.VehicleMarkingPanel.class);
        String carNo = ppOpt.map(SignageCellData.PassengerPanel::carriageNumber)
                .orElseGet(() -> vmpOpt.map(SignageCellData.VehicleMarkingPanel::carriageNumber).orElse(""));
        Optional<CabDmiClientState.Entry> dmiOpt = ctx.dmiLookup().apply(ctx.trainId());
        PassengerDisplayInfo info = dmiOpt.isPresent()
                ? PassengerDisplayInfo.fromCabDisplay(
                        dmiOpt.get().displayState(), dmiOpt.get().origin(), dmiOpt.get().destination(), carNo)
                : new PassengerDisplayInfo("", "", "", "", carNo);

        String dLower = displaysProp.toLowerCase(Locale.ROOT);
        boolean hasDest = mount.hasSign() || "both".equals(dLower) || "destination".equals(dLower)
                || path.contains("electronic_signage");
        boolean hasNum = mount.hasNumber() || "both".equals(dLower) || path.contains("carriage_number_display");
        int colOff = PanelDisplayColumnKind.fromName(props.get("display_column")).offset();
        double elapsedSec = (ctx.gameTimeTicks() + (double) ctx.partialTick()) / 20.0;
        boolean scrolls = SignTypography.requiresScroll(info);
        boolean pisNearCamera = true;
        Vec camPos = ctx.cameraPosition();
        if (scrolls && camPos != null) {
            Vec worldCar = ctx.bodyPose().translation();
            pisNearCamera = worldCar.subtract(camPos).lengthSquared() <= PIS_SCROLL_CULL_SQ;
        }
        long scrollBucket = (scrolls && pisNearCamera) ? Math.round(elapsedSec * 5.0) : 0L;
        RenderPose blockBase = SignageSurfaceEmitter.blockFacingPose(cell, facing);
        double yOff = mountedDisplay ? 0.75 : 0.5;

        if (hasDest) {
            String sid = "cpis_d_" + cellId;
            long rev = nextSurfaceRev(sid, Objects.hash(info, displaysProp, colOff, facing.ordinal(), props.get("hinge"), scrollBucket), liveSurfaces);
            emitCachedSurface(builder, sid, rev, () -> {
                Optional<MountedDisplayLayout> layoutOpt = ctx.displayLayouts().layoutFor(b);
                RenderPose destPose = layoutOpt.filter(l -> l.signOrigin() != null)
                        .map(l -> l.poseAt(cell, l.signOrigin()))
                        .orElseGet(() -> blockBase.compose(RenderPose.translated(0.5 + colOff, yOff, 0.02)));
                return SignageSurfaceEmitter.buildPassengerDisplaySurface(sid, bodyGid, rev, destPose, info, false, elapsedSec);
            });
        }
        if (hasNum) {
            String sid = "cpis_n_" + cellId;
            long rev = nextSurfaceRev(sid, Objects.hash(info.carriageNumber(), displaysProp, colOff, facing.ordinal(), props.get("hinge")), liveSurfaces);
            emitCachedSurface(builder, sid, rev, () -> {
                Optional<MountedDisplayLayout> layoutOpt = ctx.displayLayouts().layoutFor(b);
                RenderPose numPose = layoutOpt.filter(l -> l.numberOrigin() != null)
                        .map(l -> l.poseAt(cell, l.numberOrigin()))
                        .orElseGet(() -> blockBase.compose(RenderPose.translated(0.5 + colOff + (hasDest ? 0.42 : 0.0), yOff, 0.02)));
                return SignageSurfaceEmitter.buildPassengerDisplaySurface(sid, bodyGid, rev, numPose, info, true, elapsedSec);
            });
        }
    }

    private CoupledPartner resolveCoupledPartnerCached(
            long cacheKey,
            UUID carId,
            RenderPose myPose,
            Cell cell,
            String myPath,
            Face facing,
            TrainComposition composition,
            Map<UUID, RenderPose> interpolatedAllPoses,
            Function<UUID, Map<Cell, BlockStateData>> partnerCellsLookup) {
        if (composition == null || interpolatedAllPoses == null || partnerCellsLookup == null
                || composition.orderedCarriages().size() < 2) {
            return null;
        }
        CachedPartnerEntry cached = partnerCache.get(cacheKey);
        if (cached != null && cached.partnerCarId != null) {
            RenderPose ownPose = interpolatedAllPoses.get(carId);
            RenderPose pCarPose = interpolatedAllPoses.get(cached.partnerCarId);
            if (ownPose != null && pCarPose != null) {
                Map<Cell, BlockStateData> partnerCells = partnerCellsLookup.apply(cached.partnerCarId);
                if (partnerCells == cached.partnerCellsRef) {
                    Quat invOwn = ownPose.rotation().normalize().conjugate();
                    Vec relT = invOwn.rotate(pCarPose.translation().subtract(ownPose.translation()));
                    Quat relQ = invOwn.mul(pCarPose.rotation().normalize());
                    double qDot = Math.abs(relQ.x() * cached.relQx + relQ.y() * cached.relQy
                            + relQ.z() * cached.relQz + relQ.w() * cached.relQw);
                    if (Math.abs(relT.x() - cached.relTx) <= 1e-4
                            && Math.abs(relT.y() - cached.relTy) <= 1e-4
                            && Math.abs(relT.z() - cached.relTz) <= 1e-4
                            && qDot >= 0.9999995) {
                        return cached.result;
                    }
                }
            }
        }
        CoupledPartner resolved = resolveCoupledPartner(
                carId, myPose, cell, myPath, facing, composition, interpolatedAllPoses, partnerCellsLookup);
        if (resolved != null) {
            RenderPose ownPose = interpolatedAllPoses.get(carId);
            RenderPose pCarPose = interpolatedAllPoses.get(resolved.partnerCarId());
            if (ownPose != null && pCarPose != null) {
                Quat invOwn = ownPose.rotation().normalize().conjugate();
                Vec relT = invOwn.rotate(pCarPose.translation().subtract(ownPose.translation()));
                Quat relQ = invOwn.mul(pCarPose.rotation().normalize());
                if (cached == null) {
                    cached = new CachedPartnerEntry();
                    partnerCache.put(cacheKey, cached);
                }
                cached.partnerCarId = resolved.partnerCarId();
                cached.partnerCellsRef = partnerCellsLookup.apply(resolved.partnerCarId());
                cached.relTx = relT.x(); cached.relTy = relT.y(); cached.relTz = relT.z();
                cached.relQx = relQ.x(); cached.relQy = relQ.y(); cached.relQz = relQ.z(); cached.relQw = relQ.w();
                cached.result = resolved;
            }
        } else if (cached != null) {
            cached.partnerCarId = null;
            cached.result = null;
        }
        return resolved;
    }

    // ==================== Typed Signage & PIS Emission ====================

    private void emitCellSignage(
            String carKey,
            long bodyGid,
            Cell cell,
            BlockStateData b,
            String path,
            Face facing,
            Map<String, String> props,
            CarriageEmitContext ctx,
            Set<String> liveSurfaces,
            RenderSubmission.Builder builder) {
        String cellId = carKey + "_" + cellUnderscoreKey(cell);

        // 10a. Electronic PIS / Carriage Number Displays (standalone OR panel-mounted displays != none)
        String displaysProp = props.getOrDefault("displays", "none");
        PanelDisplayLayout mount = PanelDisplayLayout.fromName(displaysProp);
        boolean mountedDisplay = mount != PanelDisplayLayout.NONE
                || (!"none".equalsIgnoreCase(displaysProp) && !displaysProp.isBlank());
        boolean standaloneDisplay = path.contains("electronic_signage") || path.contains("carriage_number_display");
        Optional<SignageCellData.PassengerPanel> ppOpt = b.payloadAs(SignageCellData.PassengerPanel.class);
        Optional<SignageCellData.VehicleMarkingPanel> vmpOpt = b.payloadAs(SignageCellData.VehicleMarkingPanel.class);

        if (standaloneDisplay || mountedDisplay) {
            if (!props.containsKey("part") || "0".equals(props.get("part"))) {
                String carNo = ppOpt.map(SignageCellData.PassengerPanel::carriageNumber)
                        .orElseGet(() -> vmpOpt.map(SignageCellData.VehicleMarkingPanel::carriageNumber).orElse(""));
                Optional<CabDmiClientState.Entry> dmiOpt = ctx.dmiLookup().apply(ctx.trainId());
                PassengerDisplayInfo info = dmiOpt.isPresent()
                        ? PassengerDisplayInfo.fromCabDisplay(
                                dmiOpt.get().displayState(),
                                dmiOpt.get().origin(),
                                dmiOpt.get().destination(),
                                carNo)
                        : new PassengerDisplayInfo("", "", "", "", carNo);

                String dLower = displaysProp.toLowerCase(Locale.ROOT);
                boolean hasDest = mount.hasSign() || "both".equals(dLower) || "destination".equals(dLower)
                        || path.contains("electronic_signage");
                boolean hasNum = mount.hasNumber() || "both".equals(dLower)
                        || path.contains("carriage_number_display");
                int colOff = PanelDisplayColumnKind.fromName(props.get("display_column")).offset();
                double elapsedSec = (ctx.gameTimeTicks() + (double) ctx.partialTick()) / 20.0;
                // D3-15 FIX: delegate scroll check to SignTypography.requiresScroll (covers standalone nextStop!)
                boolean scrolls = SignTypography.requiresScroll(info);
                boolean pisNearCamera = true;
                Vec camPos = ctx.cameraPosition();
                if (scrolls && camPos != null) {
                    Vec worldCar = ctx.bodyPose().translation();
                    pisNearCamera = worldCar.subtract(camPos).lengthSquared() <= PIS_SCROLL_CULL_SQ;
                }
                long scrollBucket = (scrolls && pisNearCamera) ? Math.round(elapsedSec * 5.0) : 0L;
                RenderPose blockBase = SignageSurfaceEmitter.blockFacingPose(cell, facing);
                double yOff = mountedDisplay ? 0.75 : 0.5;

                if (hasDest) {
                    String sid = "cpis_d_" + cellId;
                    long rev = nextSurfaceRev(sid, Objects.hash(info, displaysProp, colOff, facing.ordinal(), props.get("hinge"), scrollBucket), liveSurfaces);
                    emitCachedSurface(builder, sid, rev, () -> {
                        Optional<MountedDisplayLayout> layoutOpt = ctx.displayLayouts().layoutFor(b);
                        RenderPose destPose = layoutOpt.filter(l -> l.signOrigin() != null)
                                .map(l -> l.poseAt(cell, l.signOrigin()))
                                .orElseGet(() -> blockBase.compose(RenderPose.translated(0.5 + colOff, yOff, 0.02)));
                        return SignageSurfaceEmitter.buildPassengerDisplaySurface(
                                sid, bodyGid, rev, destPose, info, false, elapsedSec);
                    });
                }
                if (hasNum) {
                    String sid = "cpis_n_" + cellId;
                    long rev = nextSurfaceRev(sid, Objects.hash(info.carriageNumber(), displaysProp, colOff, facing.ordinal(), props.get("hinge")), liveSurfaces);
                    emitCachedSurface(builder, sid, rev, () -> {
                        Optional<MountedDisplayLayout> layoutOpt = ctx.displayLayouts().layoutFor(b);
                        RenderPose numPose = layoutOpt.filter(l -> l.numberOrigin() != null)
                                .map(l -> l.poseAt(cell, l.numberOrigin()))
                                .orElseGet(() -> blockBase.compose(
                                        RenderPose.translated(0.5 + colOff + (hasDest ? 0.42 : 0.0), yOff, 0.02)));
                        return SignageSurfaceEmitter.buildPassengerDisplaySurface(
                                sid, bodyGid, rev, numPose, info, true, elapsedSec);
                    });
                }
            }
            if (standaloneDisplay) return;
        }

        // 10b. Traditional Lacquered Destination Board (水牌)
        Optional<SignageCellData.LacqueredBoard> lbOpt = b.payloadAs(SignageCellData.LacqueredBoard.class);
        if (lbOpt.isPresent() || "laquered_board_block".equals(path) || "laquered_board".equals(path) || path.contains("lacquered_board")) {
            SignageCellData.LacqueredBoard lb = lbOpt.orElse(SignageCellData.LacqueredBoard.DEFAULT);
            String sid = "clb_" + cellId;
            long rev = nextSurfaceRev(sid, Objects.hash(lb, facing.ordinal()), liveSurfaces);
            emitCachedSurface(builder, sid, rev, () ->
                    SignageSurfaceEmitter.buildLacqueredBoardSurface(sid, bodyGid, rev, cell, facing, lb));
            return;
        }

        // 10c. Traditional Carriage Type Sign (车种牌)
        Optional<SignageCellData.CarriageTypeSign> ctsOpt = b.payloadAs(SignageCellData.CarriageTypeSign.class);
        if (ctsOpt.isPresent() || "train_bottom_panel_block".equals(path) || path.contains("carriage_type_sign")) {
            SignageCellData.CarriageTypeSign cts = ctsOpt.orElse(SignageCellData.CarriageTypeSign.DEFAULT);
            boolean mirror = "true".equalsIgnoreCase(props.get("open")) || "true".equalsIgnoreCase(props.get("mirror"));
            String sid = "cts_" + cellId;
            long rev = nextSurfaceRev(sid, Objects.hash(cts, mirror, facing.ordinal()), liveSurfaces);
            emitCachedSurface(builder, sid, rev, () ->
                    SignageSurfaceEmitter.buildCarriageTypeSignSurface(sid, bodyGid, rev, cell, facing, mirror, cts));
            return;
        }

        // 10d. Traditional Carriage No Sign (车厢号牌 — D3-20 0..8/64 UV crop)
        Optional<SignageCellData.CarriageNoSign> cnoOpt = b.payloadAs(SignageCellData.CarriageNoSign.class);
        if (cnoOpt.isPresent() || "train_no_block".equals(path) || path.contains("carriage_no_sign")) {
            SignageCellData.CarriageNoSign cno = cnoOpt.orElse(SignageCellData.CarriageNoSign.DEFAULT);
            String sid = "cno_" + cellId;
            long rev = nextSurfaceRev(sid, Objects.hash(cno, facing.ordinal()), liveSurfaces);
            emitCachedSurface(builder, sid, rev, () ->
                    SignageSurfaceEmitter.buildCarriageNoSignSurface(sid, bodyGid, rev, cell, facing, cno));
            return;
        }

        // 10e. Traditional Train Speed Sign (限速牌)
        Optional<SignageCellData.TrainSpeedSign> tspOpt = b.payloadAs(SignageCellData.TrainSpeedSign.class);
        if (tspOpt.isPresent() || "train_speed_block".equals(path) || path.contains("speed_sign")) {
            SignageCellData.TrainSpeedSign tsp = tspOpt.orElse(SignageCellData.TrainSpeedSign.DEFAULT);
            SlabTypes slabType = SlabTypes.fromName(props.get("type"), SlabTypes.S25B);
            boolean upperHeight = slabType.usesUpperSpeedSignHeight();
            String sid = "csp_" + cellId;
            long rev = nextSurfaceRev(sid, Objects.hash(tsp, upperHeight, facing.ordinal()), liveSurfaces);
            emitCachedSurface(builder, sid, rev, () ->
                    SignageSurfaceEmitter.buildTrainSpeedSignSurface(sid, bodyGid, rev, cell, facing, upperHeight, tsp));
            return;
        }

        // 10f. CRH2A Head Number Plates (both tapered lower side panels)
        if ("crh2a_head".equals(path) || "crh2a_physical_head".equals(path)) {
            Optional<HeadCellData.Crh2Head> crh2Opt = b.payloadAs(HeadCellData.Crh2Head.class);
            if (crh2Opt.isPresent() && !crh2Opt.get().number().isBlank()) {
                String sid = "chead_" + cellId;
                long rev = nextSurfaceRev(sid, Objects.hash(path, crh2Opt.get().number(), facing.ordinal()), liveSurfaces);
                HeadPlateSurfaceEmitter.emitCrh2aHeadNumber(builder, sid, bodyGid, rev, cell, facing, crh2Opt.get());
            }
            return;
        }

        // 10g. Ground Station Sign (if placed inside a carriage, root part=1)
        Optional<SignageCellData.GroundStationSign> gssOpt = b.payloadAs(SignageCellData.GroundStationSign.class);
        if (gssOpt.isPresent() || "ground_station_sign".equals(path)) {
            if (!props.containsKey("part") || Integer.toString(GroundStationSignService.ROOT_PART_INDEX).equals(props.get("part"))) {
                SignageCellData.GroundStationSign gss = gssOpt.orElse(SignageCellData.GroundStationSign.DEFAULT);
                GroundStationSignService.SignContent content = GroundStationSignService.SignContent.fromFields(
                        gss.fields().toArray(new String[0]), gss.fontStyle());
                String prefix = "cgss_" + carKey;
                long rev = nextSurfaceRev(prefix + "_" + cellUnderscoreKey(cell), Objects.hash(gss, facing.ordinal()), liveSurfaces);
                GroundStationSignService.emitSurfaces(builder, prefix, bodyGid, rev, cell, facing, content);
            }
            return;
        }

        // 10h. Modern Vehicle Marking Panels (CRH1A/CRH2A curved D3-07 depth profile & 25G flat)
        if (vmpOpt.isPresent()) {
            if (props.containsKey("part") && !"0".equals(props.get("part"))) return;
            SignageCellData.VehicleMarkingPanel vmp = vmpOpt.get();
            if (!vmp.hasMarkings()) return;
            boolean rightHinge = "right".equalsIgnoreCase(props.get("hinge"));
            PanelMarkingProfile profile = PanelMarkingProfile.inferFromModelName(path);
            AABB area = resolveMarkingBounds(path, rightHinge);
            int slots = PanelAttachmentPicker.markingSlots(area);
            String sid = "cmrk_" + cellId;
            long rev = nextSurfaceRev(sid, Objects.hash(vmp, facing.ordinal(), rightHinge, area, slots, profile), liveSurfaces);
            emitCachedSurface(builder, sid, rev, () -> {
                String modelId = CarriageRenderEmitter.blockStateGeometryId(b);
                return SignageSurfaceEmitter.buildVehicleMarkingSurface(
                        sid, bodyGid, rev, SignageSurfaceEmitter.blockFacingPose(cell, facing),
                        area, slots, profile, vmp, ctx.triangleSource(), modelId, "cutout");
            });
        }
    }

    private void emitSignageAttachment(
            String carKey,
            long bodyGid,
            Cell anchorCell,
            UUID attachmentId,
            SignageAttachmentPayload sap,
            Set<String> liveSurfaces,
            RenderSubmission.Builder builder) {
        if (anchorCell == null || sap == null) return;
        Face facing = sap.facing();
        String sidBase = "csatt_" + carKey + "_" + shortId(attachmentId);
        if (sap.signageData().isPresent()) {
            SignageCellData sd = sap.signageData().get();
            long rev = nextSurfaceRev(sidBase, Objects.hash(sd, facing.ordinal(), sap.leftSide(), anchorCell), liveSurfaces);
            emitCachedSurface(builder, sidBase, rev, () -> {
                if (sd instanceof SignageCellData.LacqueredBoard lb) {
                    return SignageSurfaceEmitter.buildLacqueredBoardSurface(
                            sidBase, bodyGid, rev, anchorCell, facing, lb);
                } else if (sd instanceof SignageCellData.CarriageTypeSign cts) {
                    return SignageSurfaceEmitter.buildCarriageTypeSignSurface(
                            sidBase, bodyGid, rev, anchorCell, facing, !sap.leftSide(), cts);
                } else if (sd instanceof SignageCellData.CarriageNoSign cno) {
                    return SignageSurfaceEmitter.buildCarriageNoSignSurface(
                            sidBase, bodyGid, rev, anchorCell, facing, cno);
                } else if (sd instanceof SignageCellData.TrainSpeedSign tsp) {
                    return SignageSurfaceEmitter.buildTrainSpeedSignSurface(
                            sidBase, bodyGid, rev, anchorCell, facing, true, tsp);
                } else if (sd instanceof SignageCellData.VehicleMarkingPanel vmp && vmp.hasMarkings()) {
                    PanelMarkingProfile profile = PanelMarkingProfile.inferFromModelName(sap.kind());
                    AABB area = resolveMarkingBounds(sap.kind(), !sap.leftSide());
                    int slots = PanelAttachmentPicker.markingSlots(area);
                    return SignageSurfaceEmitter.buildVehicleMarkingSurface(
                            sidBase, bodyGid, rev, SignageSurfaceEmitter.blockFacingPose(anchorCell, facing),
                            area, slots, profile, vmp);
                }
                return null;
            });
            return;
        }
        if (!sap.text().isBlank()) {
            long rev = nextSurfaceRev(sidBase, Objects.hash(sap, anchorCell), liveSurfaces);
            emitCachedSurface(builder, sidBase, rev, () -> {
                int canW = 256;
                int canH = 64;
                double physH = Math.max(0.12, 0.25 * sap.scale());
                double physW = physH * (canW / (double) canH);
                int argb = 0xFF000000 | (sap.colorRgb() & 0xFFFFFF);
                VectorTextSurface.TextRun run = VectorTextSurface.TextRun.signUniform(
                        sap.text(), sap.fontId(), canW * 0.5f, canH * 0.12f, canH * 0.76f,
                        argb, VectorTextSurface.TextAlign.CENTER, canW * 0.94f);
                RenderPose pose = SignageSurfaceEmitter.blockFacingPose(anchorCell, facing)
                        .compose(RenderPose.translated(0.5 + sap.offsetU(), 0.5 + sap.offsetV(), SignageSurfaceEmitter.MARKING_PROUD_OFFSET));
                return new VectorTextSurface(
                        sidBase, bodyGid, rev, pose, physW, physH, canW, canH,
                        0x00000000, false, List.of(), List.of(), List.of(run), List.of());
            });
        }
    }

    // ==================== Inter-Carriage Partner Resolution (D3-02 Interpolated) ====================

    private record CoupledPartner(
            UUID partnerCarId,
            String partnerPath,
            String partnerVariant,
            BellowsDeformation.PartnerMount partnerBlockLocalMount,
            Vec partnerContactInMyBody
    ) {}

    /**
     * Resolves the mating coupler / end-face block on the adjacent coupled carriage strictly from
     * sub-tick {@code interpolatedAllPoses} ({@code D3-02}) using {@link BellowsDeformation.PartnerMount#between}.
     */
    private CoupledPartner resolveCoupledPartner(
            UUID carId,
            RenderPose myPose,
            Cell cell,
            String myPath,
            Face facing,
            TrainComposition composition,
            Map<UUID, RenderPose> interpolatedAllPoses,
            Function<UUID, Map<Cell, BlockStateData>> partnerCellsLookup) {
        if (composition == null || interpolatedAllPoses == null || partnerCellsLookup == null
                || composition.orderedCarriages().size() < 2) {
            return null;
        }
        RenderPose ownPose = interpolatedAllPoses.get(carId);
        if (ownPose == null) return null;
        List<UUID> cars = composition.orderedCarriages();
        int idx = cars.indexOf(carId);
        if (idx < 0) return null;

        Vec outwardWorld = ownPose.rotation().normalize().rotate(outwardVector(facing));
        Vec cellWorld = ownPose.transformPoint(new Vec(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5));

        UUID bestNeighbor = null;
        double bestDot = 0.25;
        for (int dirSign = -1; dirSign <= 1; dirSign += 2) {
            int nIdx = idx + dirSign;
            if (nIdx < 0 || nIdx >= cars.size()) continue;
            UUID nId = cars.get(nIdx);
            RenderPose nPose = interpolatedAllPoses.get(nId);
            if (nPose == null) continue;
            Vec delta = nPose.translation().subtract(cellWorld);
            double len = delta.length();
            if (len < 1e-4 || len > PARTNER_MAX_CARRIAGE_DIST) continue;
            double dot = delta.scale(1.0 / len).dot(outwardWorld);
            if (dot > bestDot) {
                bestDot = dot;
                bestNeighbor = nId;
            }
        }
        if (bestNeighbor == null) return null;
        RenderPose pCarPose = interpolatedAllPoses.get(bestNeighbor);
        if (pCarPose == null) return null;

        Map<Cell, BlockStateData> partnerCells = partnerCellsLookup.apply(bestNeighbor);
        if (partnerCells == null || partnerCells.isEmpty()) return null;

        List<DynamicCellEntry> partnerCouplers = indexForCarriage(bestNeighbor, partnerCells).couplerAndEndFaceCells();
        if (partnerCouplers.isEmpty()) return null;

        Cell pCell = null;
        Face pFacing = null;
        String pPath = "";
        String pVariant = "original";
        double bestDistSq = PARTNER_MAX_COUPLER_DIST_SQ;

        for (int ci = 0, cn = partnerCouplers.size(); ci < cn; ci++) {
            DynamicCellEntry dce = partnerCouplers.get(ci);
            BlockStateData bd = dce.state();
            Cell c2 = dce.cell();
            Face f2 = dce.facing();
            Vec c2OutWorld = pCarPose.rotation().normalize().rotate(outwardVector(f2));
            if (c2OutWorld.dot(outwardWorld) > -0.25) continue;
            Vec c2World = pCarPose.transformPoint(new Vec(c2.x() + 0.5, c2.y() + 0.5, c2.z() + 0.5));
            double d2 = c2World.subtract(cellWorld).lengthSquared();
            if (d2 < bestDistSq) {
                bestDistSq = d2;
                pCell = c2;
                pFacing = f2;
                pPath = bd.blockId().path();
                pVariant = bd.properties().getOrDefault("variant", "original");
            }
        }
        if (pCell == null) return null;

        BellowsDeformation.PartnerMount blockLocalMount = BellowsDeformation.PartnerMount.between(
                ownPose, cell, facing, pCarPose, pCell, pFacing);

        Vec myPivotInMyBody = rotatedBlockPoint(cell, facing, CouplerRenderEmitter.armPivotForBlock(myPath));
        Vec myPivotWorld = ownPose.transformPoint(myPivotInMyBody);
        Vec pPivotInPBody = rotatedBlockPoint(pCell, pFacing, CouplerRenderEmitter.armPivotForBlock(pPath));
        Vec pPivotWorld = pCarPose.transformPoint(pPivotInPBody);
        Vec chord = pPivotWorld.subtract(myPivotWorld);
        Vec contactWorld;
        if (chord.dot(outwardWorld) > 1e-4) {
            double myArmLen = armLengthForCoupler(myPath);
            double pArmLen = armLengthForCoupler(pPath);
            double denom = myArmLen + pArmLen;
            double fraction = denom > 1e-6 ? (myArmLen / denom) : 0.5;
            contactWorld = myPivotWorld.add(chord.scale(fraction));
        } else {
            Vec pContactInPBody = rotatedBlockPoint(pCell, pFacing, contactPointForCoupler(pPath));
            contactWorld = pCarPose.transformPoint(pContactInPBody);
        }
        Vec pContactInMyBody = ownPose.rotation().normalize().conjugate()
                .rotate(contactWorld.subtract(ownPose.translation()));
        return new CoupledPartner(bestNeighbor, pPath, pVariant, blockLocalMount, pContactInMyBody);
    }

    // ==================== Coupler & Adapter Stack Helpers ====================

    private static double facingYawRadians(Face facing) {
        return switch (facing == null ? Face.NORTH : facing) {
            case EAST -> -Math.PI * 0.5;
            case SOUTH -> Math.PI;
            case WEST -> Math.PI * 0.5;
            default -> 0.0;
        };
    }

    private double smoothCouplerYaw(long gid, double targetYaw, boolean coupled) {
        Double prev = couplerAimYaw.get(gid);
        if (prev == null || coupled) {
            couplerAimYaw.put(gid, targetYaw);
            return targetYaw;
        }
        double diff = Math.atan2(Math.sin(targetYaw - prev), Math.cos(targetYaw - prev));
        if (Math.abs(diff) <= 0.002) {
            couplerAimYaw.put(gid, targetYaw);
            return targetYaw;
        }
        double next = prev + diff * 0.20;
        couplerAimYaw.put(gid, next);
        return next;
    }

    private static List<ModelPartRef> emitPivotLocalCouplerArm(
            String modelOrPath,
            float progress,
            CouplerCellData.AdapterRecord adapter,
            float adapterKnuckleProgress) {
        if (adapter == null || adapter.items().size() <= 1) {
            String adapterId = adapter != null ? adapter.outer().itemId() : "";
            return CouplerRenderEmitter.emitMovingArm(modelOrPath, progress, adapterId, adapterKnuckleProgress);
        }
        List<ModelPartRef> out = new ArrayList<>(CouplerRenderEmitter.emitMovingArm(modelOrPath, progress, "", 0.0f));
        Mat4 armContact = CouplerCoverKinematics.armAtAxis(CouplerRenderEmitter.armPivotForBlock(modelOrPath))
                .mul(Mat4.translation(contactPointForCoupler(modelOrPath)));
        String canonicalBase = canonicalCouplerModelForPath(modelOrPath);
        out.addAll(CouplerRenderEmitter.emitAdapterStack(adapter, canonicalBase, armContact, adapterKnuckleProgress));
        return out;
    }

    private static List<ModelPartRef> emitWorldCouplerDynamicParts(
            String modelId,
            Face facing,
            float progress,
            CouplerCellData.AdapterRecord adapter,
            float adapterKnuckleProgress) {
        if (adapter == null || adapter.items().size() <= 1) {
            String adapterId = adapter != null ? adapter.outer().itemId() : "";
            return CouplerRenderEmitter.emitWorldCoupler(
                    modelId, facing, progress, adapterId, adapterKnuckleProgress, false);
        }
        List<ModelPartRef> out = new ArrayList<>(CouplerRenderEmitter.emitWorldCoupler(
                modelId, facing, progress, "", 0.0f, false));
        Mat4 rootContact = InterCarriageVisualEmitter.blockFacingTransform(facing)
                .mul(Mat4.translation(contactPointForCoupler(modelId)));
        out.addAll(CouplerRenderEmitter.emitAdapterStack(adapter, modelId, rootContact, adapterKnuckleProgress));
        return out;
    }

    private static double armLengthForCoupler(String modelOrPath) {
        return CouplerRenderEmitter.armPivotForBlock(modelOrPath)
                .subtract(contactPointForCoupler(modelOrPath))
                .length();
    }

    private static Vec contactPointForCoupler(String modelOrPath) {
        String key = modelOrPath == null ? "" : modelOrPath.toLowerCase(Locale.ROOT);
        if (key.contains("crh2_auto") || key.contains("crh2a_auto") || key.contains("tightlock")) {
            return CRH2_AUTO_CONTACT;
        }
        if (key.contains("carriage25g_endface")) {
            return CouplerRenderEmitter.CARRIAGE25_CONTACT;
        }
        if (key.contains("crh2_semiauto") || key.contains("crh2a_endface")) {
            return new Vec(0.5, 0.45, -0.3125);
        }
        if (key.contains("crh1a_semipermanent") || key.contains("crh1a_endface")) {
            return new Vec(0.5, 10.6 / 16.0, (24.0 - 32.1) / 16.0);
        }
        if (key.contains("crh1a_head")) {
            return new Vec(0.5, 0.6, -2.55);
        }
        if (key.contains("ss7d_head")) {
            return new Vec(0.5, 0.6051, -1.666616875);
        }
        if (key.contains("scharfenberg")) {
            return new Vec(0.5, 0.6, -0.35);
        }
        return JANNEY_CONTACT;
    }

    private static String canonicalCouplerModelForPath(String modelOrPath) {
        if (modelOrPath == null) return CouplerAdapterRules.KNUCKLE_MODEL;
        String lower = modelOrPath.toLowerCase(Locale.ROOT);
        if (lower.contains("crh2_auto") || lower.contains("crh2a_auto")) return CouplerAdapterRules.AUTO_MODEL;
        if (lower.contains("carriage25g_endface")) return CouplerAdapterRules.KNUCKLE_MODEL;
        if (lower.contains("scharfenberg")) return CouplerAdapterRules.SCHARFENBERG_MODEL;
        return CouplerAdapterRules.canonicalizeModelId(modelOrPath);
    }

    // ==================== FreePlace, Sticker & Asset Helpers ====================

    private static FreePlaceConfig resolveFreePlaceConfig(BlockStateData b, String path) {
        Optional<FreePlaceCellData> fpOpt = b.payloadAs(FreePlaceCellData.class);
        if (fpOpt.isPresent()) {
            FreePlaceConfig cfg = FreePlaceConfig.fromCellData(fpOpt.get());
            if (path.startsWith("carriage25g_ac_") && !fpOpt.get().modelId().startsWith("hexie:carriage25g_ac_")) {
                return cfg.withModel("hexie:" + path);
            }
            return cfg;
        }
        Optional<FreePlaceModel> byBlock = FreePlaceModel.findByBlockId(b.blockId()).filter(m -> !m.seat());
        if (byBlock.isPresent()) {
            return new FreePlaceConfig(byBlock.get().id(), 0f, 0f, 0f, 0f, 0f, 0f);
        }
        return FreePlaceConfig.DEFAULT;
    }

    private static void queueBuiltinDefaultTextures(
            AssetAvailability assets,
            Map<String, DynamicTextureSpec> pendingTextures,
            boolean includeRoofSlots,
            boolean includeOmniFaces) {
        boolean needBase = !pendingTextures.containsKey(CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID)
                || !pendingTextures.containsKey(CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID);
        boolean needRoof = includeRoofSlots
                && !pendingTextures.containsKey(CustomSceneEmitter.defaultRoofSlotTexId(RoofPaintSlot.values()[0]));
        boolean needOmni = includeOmniFaces
                && !pendingTextures.containsKey(CustomSceneEmitter.defaultOmniFaceTexId(PaintFace.FRONT));
        if (!needBase && !needRoof && !needOmni) return;
        Map<String, DynamicTextureSpec> defaults = assets.builtinDefaultTextures();
        if (defaults == null || defaults.isEmpty()) return;
        putDefaultTex(defaults, CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, pendingTextures);
        putDefaultTex(defaults, CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID, pendingTextures);
        if (includeRoofSlots) {
            for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                putDefaultTex(defaults, CustomSceneEmitter.defaultRoofSlotTexId(slot), pendingTextures);
            }
        }
        if (includeOmniFaces) {
            for (PaintFace pf : PaintFace.values()) {
                putDefaultTex(defaults, CustomSceneEmitter.defaultOmniFaceTexId(pf), pendingTextures);
            }
        }
    }

    private static void putDefaultTex(
            Map<String, DynamicTextureSpec> defaults,
            String texId,
            Map<String, DynamicTextureSpec> sink) {
        if (sink.containsKey(texId)) return;
        DynamicTextureSpec spec = defaults.get(texId);
        if (spec != null) {
            sink.put(texId, spec);
        }
    }

    private static void queueTexture(
            String texId,
            String hash,
            AssetAvailability assets,
            Map<String, DynamicTextureSpec> sink) {
        if (texId == null || hash == null || hash.isEmpty() || sink.containsKey(texId)) return;
        DynamicTextureSpec spec = assets.textureSpec(texId, hash);
        if (spec != null) {
            sink.put(texId, spec);
        }
    }

    /**
     * Emits unstickered world FreePaint (Panel/Roof/Omni) blocks using the EXACT same content-addressed
     * shared per-config GPU-resident assets ({@code hexie:fpp_cfg:} / {@code fpr_cfg:} / {@code fpo_cfg:})
     * used by moving carriages (zero static-only mesh caches), grouped per 16x16x16 section for MDI
     * instancing while leaving stickered FreePaint cells in the returned list for Channel F cutouts.
     */
    private List<DynamicCellEntry> emitWorldFreePaintSectionBatches(
            UUID carId,
            List<DynamicCellEntry> allCells,
            List<StickerEntry> carWindows,
            List<StickerEntry> carDecals,
            AssetAvailability assets,
            Map<String, DynamicTextureSpec> texSink,
            Set<Long> liveChildren,
            RenderSubmission.Builder builder) {
        if (allCells.isEmpty()) {
            worldFpBatchesByCarriage.remove(carId);
            return allCells;
        }

        long curAssetGen = assets.assetGeneration();
        CachedWorldFpBatches cached = worldFpBatchesByCarriage.get(carId);
        if (cached != null
                && cached.allCellsRef == allCells
                && cached.carWindowsRef == carWindows
                && cached.carDecalsRef == carDecals
                && cached.assetGen == curAssetGen) {
            if (cached.needBase || cached.needRoof || cached.needOmni) {
                queueBuiltinDefaultTextures(assets, texSink, cached.needRoof, cached.needOmni);
            }
            List<String> pHashes = cached.paintHashes;
            for (int i = 0, n = pHashes.size(); i < n; i++) {
                String h = pHashes.get(i);
                queueTexture("paint:" + h, h, assets, texSink);
            }
            List<ActionGroupFrame> frames = cached.frames;
            for (int i = 0, n = frames.size(); i < n; i++) {
                ActionGroupFrame f = frames.get(i);
                liveChildren.add(f.groupId());
                builder.addGroup(f);
            }
            return cached.remaining;
        }

        Set<Cell> stickered = null;
        if (!carWindows.isEmpty() || !carDecals.isEmpty()) {
            stickered = new HashSet<>(16);
            for (int i = 0, n = carWindows.size(); i < n; i++) {
                stickered.addAll(carWindows.get(i).affectedCells());
            }
            for (int i = 0, n = carDecals.size(); i < n; i++) {
                if (carDecals.get(i).decal().hasImage()) {
                    stickered.addAll(carDecals.get(i).affectedCells());
                }
            }
        }

        record SectionBatch(int sx, int sy, int sz, List<ModelPartRef> parts, long[] sig) {}
        Map<Cell, SectionBatch> bySection = null;
        List<DynamicCellEntry> remaining = null;
        Set<String> paintHashSet = null;
        boolean needBase = false, needRoof = false, needOmni = false;

        for (int i = 0, n = allCells.size(); i < n; i++) {
            DynamicCellEntry dce = allCells.get(i);
            String path = dce.state().blockId().path();
            boolean isPanel = "free_paint_panel".equals(path);
            boolean isRoof = !isPanel && "free_paint_roof".equals(path);
            boolean isOmni = !isPanel && !isRoof && "free_paint_omni".equals(path);
            Cell cell = dce.cell();
            if ((!isPanel && !isRoof && !isOmni) || (stickered != null && stickered.contains(cell))) {
                if (remaining != null) remaining.add(dce);
                continue;
            }
            if (bySection == null) {
                bySection = new java.util.LinkedHashMap<>();
                remaining = new ArrayList<>(Math.max(16, allCells.size() - i));
                for (int prev = 0; prev < i; prev++) {
                    remaining.add(allCells.get(prev));
                }
            }
            BlockStateData b = dce.state();
            Face facing = dce.facing();
            int sx = cell.x() >> 4, sy = cell.y() >> 4, sz = cell.z() >> 4;
            RenderPose localPose = RenderPose.translated(
                    cell.x() - (sx << 4), cell.y() - (sy << 4), cell.z() - (sz << 4));
            ModelPartRef part;
            long partSig;
            long readyMask = 0L;
            if (isPanel) {
                needBase = true;
                PanelConfig cfg = b.payloadAs(FreePaintPanelCellData.class)
                        .map(PanelConfig::fromCellData)
                        .orElse(PanelConfig.DEFAULT);
                int hIdx = 0;
                for (String h : cfg.allReferencedHashes()) {
                    if (paintHashSet == null) paintHashSet = new java.util.LinkedHashSet<>();
                    paintHashSet.add(h);
                    queueTexture("paint:" + h, h, assets, texSink);
                    if (assets.hasTexture(h)) readyMask = readyMask * 31L + (hIdx + 1L);
                    hIdx++;
                }
                long cfgSig = cfg.renderSignature();
                String geomId = "hexie:fpp_cfg:" + Long.toHexString(cfgSig) + "_" + facing.ordinal() + "_" + Long.toHexString(readyMask);
                if (emittedSharedProceduralGeomIds.add(geomId) && !assets.hasCompiledGeometry(geomId, 1L)) {
                    builder.addProceduralMesh(CustomSceneEmitter.buildFreePaintPanelMesh(
                            geomId, 1L, 0.0, 0.0, 0.0, facing, cfg, assets::hasTexture));
                }
                part = ModelPartRef.of(geomId, CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, localPose);
                partSig = (cfgSig * 31L + facing.ordinal() * 17L + readyMask) ^ cell.hashCode();
            } else if (isRoof) {
                needBase = true;
                needRoof = true;
                RoofConfig cfg = b.payloadAs(FreePaintRoofCellData.class)
                        .map(RoofConfig::fromCellData)
                        .orElse(RoofConfig.DEFAULT);
                boolean acOpen = "true".equalsIgnoreCase(b.properties().get("open"));
                int hIdx = 0;
                for (String h : cfg.allReferencedHashes()) {
                    if (paintHashSet == null) paintHashSet = new java.util.LinkedHashSet<>();
                    paintHashSet.add(h);
                    queueTexture("paint:" + h, h, assets, texSink);
                    if (assets.hasTexture(h)) readyMask = readyMask * 31L + (hIdx + 1L);
                    hIdx++;
                }
                long cfgSig = CustomSceneEmitter.roofSignature(cfg);
                String geomId = "hexie:fpr_cfg:" + Long.toHexString(cfgSig) + "_" + facing.ordinal()
                        + "_" + (acOpen ? 1 : 0) + "_" + Long.toHexString(readyMask);
                if (emittedSharedProceduralGeomIds.add(geomId) && !assets.hasCompiledGeometry(geomId, 1L)) {
                    builder.addProceduralMesh(CustomSceneEmitter.buildFreePaintRoofMesh(
                            geomId, 1L, facing, cfg, acOpen, assets::hasTexture));
                }
                part = ModelPartRef.of(geomId, "solid", localPose);
                partSig = (cfgSig * 31L + facing.ordinal() * 13L + (acOpen ? 1L : 0L) + readyMask) ^ cell.hashCode();
            } else {
                needBase = true;
                needOmni = true;
                OmniConfig cfg = b.payloadAs(FreePaintOmniCellData.class)
                        .map(OmniConfig::fromCellData)
                        .orElse(OmniConfig.DEFAULT);
                int hIdx = 0;
                for (String h : cfg.allReferencedHashes()) {
                    if (paintHashSet == null) paintHashSet = new java.util.LinkedHashSet<>();
                    paintHashSet.add(h);
                    queueTexture("paint:" + h, h, assets, texSink);
                    if (assets.hasTexture(h)) readyMask = readyMask * 31L + (hIdx + 1L);
                    hIdx++;
                }
                long cfgSig = CustomSceneEmitter.omniSignature(cfg);
                String geomId = "hexie:fpo_cfg:" + Long.toHexString(cfgSig) + "_" + facing.ordinal() + "_" + Long.toHexString(readyMask);
                if (emittedSharedProceduralGeomIds.add(geomId) && !assets.hasCompiledGeometry(geomId, 1L)) {
                    builder.addProceduralMesh(CustomSceneEmitter.buildFreePaintOmniMesh(
                            geomId, 1L, 0.0, 0.0, 0.0, facing, cfg, assets::hasTexture));
                }
                part = ModelPartRef.of(geomId, CustomSceneEmitter.defaultOmniFaceTexId(PaintFace.FRONT), localPose);
                partSig = (cfgSig * 31L + facing.ordinal() * 19L + readyMask) ^ cell.hashCode();
            }
            Cell secKey = new Cell(sx, sy, sz);
            SectionBatch sb = bySection.computeIfAbsent(secKey,
                    k -> new SectionBatch(k.x(), k.y(), k.z(), new ArrayList<>(16), new long[]{17L}));
            sb.parts.add(part);
            sb.sig[0] = sb.sig[0] * 31L + partSig;
        }

        if (bySection == null) {
            worldFpBatchesByCarriage.put(carId, new CachedWorldFpBatches(
                    allCells, carWindows, carDecals, curAssetGen,
                    false, false, false, List.of(), List.of(), allCells));
            return allCells;
        }
        if (needBase || needRoof || needOmni) {
            queueBuiltinDefaultTextures(assets, texSink, needRoof, needOmni);
        }

        List<ActionGroupFrame> builtFrames = new ArrayList<>(bySection.size());
        for (SectionBatch sb : bySection.values()) {
            long gid = ActionGroupId.forMovingPart(carId, "wfp_sec:" + sb.sx + "_" + sb.sy + "_" + sb.sz);
            long rev = nextRev(gid, sb.sig[0] ^ (sb.parts.size() * 0x9E3779B97F4A7C15L));
            ActionGroupFrame frame = new ActionGroupFrame(
                    gid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    rev, RenderPose.translated(sb.sx << 4, sb.sy << 4, sb.sz << 4),
                    Optional.empty(), List.copyOf(sb.parts), InstanceParams.DEFAULT);
            liveChildren.add(gid);
            builder.addGroup(frame);
            builtFrames.add(frame);
        }
        List<DynamicCellEntry> remOut = remaining == null ? List.of() : List.copyOf(remaining);
        worldFpBatchesByCarriage.put(carId, new CachedWorldFpBatches(
                allCells, carWindows, carDecals, curAssetGen,
                needBase, needRoof, needOmni,
                paintHashSet == null ? List.of() : List.copyOf(paintHashSet),
                List.copyOf(builtFrames),
                remOut));
        return remOut;
    }

    private static long emitCellLocalCarriageStickers(
            RenderSubmission.Builder builder,
            long childGid,
            Cell cell,
            List<StickerEntry> carWindows,
            List<StickerEntry> carDecals) {
        long sig = 0L;
        long seq = 1L;
        for (StickerEntry se : carWindows) {
            if (!se.affectedCells().contains(cell)) continue;
            sig = sig * 31L + se.id().hashCode() * 17L + se.revision();
            emitCellLocalSticker(builder, childGid, (childGid << 8) ^ (seq++), cell, se);
        }
        for (StickerEntry se : carDecals) {
            if (!se.affectedCells().contains(cell)) continue;
            sig = sig * 31L + se.id().hashCode() * 19L + se.revision();
            emitCellLocalSticker(builder, childGid, (childGid << 8) ^ (seq++), cell, se);
        }
        return sig;
    }

    private static void emitCellLocalSticker(
            RenderSubmission.Builder builder,
            long childGid,
            long openingId,
            Cell cell,
            StickerEntry se) {
        OpeningCutoutSubmission op = se.toChannelFSubmission(childGid, openingId, false);
        Vec t = op.placement().translation();
        RenderPose localPlacement = new RenderPose(
                new Vec(t.x() - cell.x(), t.y() - cell.y(), t.z() - cell.z()),
                op.placement().rotation(),
                op.placement().scale(),
                op.placement().mirrorX(),
                op.placement().mirrorY(),
                op.placement().mirrorZ());
        builder.addOpening(new OpeningCutoutSubmission(
                childGid, op.openingId(), op.kind(), localPlacement, op.inwardNormal(),
                op.maskOrImageId(), op.parameters()));
    }

    // ==================== Chasers & Revision Helpers ====================

    private float stepLinearChaser(long gid, float target, float step) {
        LinearChaser chaser = chasers.computeIfAbsent(gid, k -> new LinearChaser(target));
        chaser.advance(target, step);
        return chaser.current();
    }

    private float stepDoorChaser(long gid, String blockPath, boolean open) {
        float initial = open ? 1.0f : 0.0f;
        LinearChaser chaser = chasers.computeIfAbsent(gid, k -> new LinearChaser(initial));
        float prev = chaser.current();
        float next = DoorKinematics.stepDoorTick(blockPath, prev, open);
        chaser.set(prev, next);
        return next;
    }

    private float stepWorkbenchDoorChaser(long gid, boolean open, int durationTicks) {
        float initial = open ? 1.0f : 0.0f;
        LinearChaser chaser = chasers.computeIfAbsent(gid, k -> new LinearChaser(initial));
        float prev = chaser.current();
        float next = DoorKinematics.stepWorkbenchDoor(prev, open, durationTicks);
        chaser.set(prev, next);
        return next;
    }

    private float sampleChaser(long gid, float fallbackTarget, float partialTick) {
        LinearChaser chaser = chasers.get(gid);
        return chaser != null ? chaser.value(partialTick) : fallbackTarget;
    }

    private long nextRev(long gid, long contentSig) {
        Long prevSig = groupSigs.get(gid);
        Long prevRev = groupRevs.get(gid);
        if (prevSig != null && prevSig == contentSig && prevRev != null) {
            return prevRev;
        }
        long next = (prevRev == null ? 0L : prevRev) + 1L;
        groupSigs.put(gid, contentSig);
        groupRevs.put(gid, next);
        return next;
    }

    private long nextSurfaceRev(String surfaceId, long contentSig, Set<String> liveSurfaces) {
        if (liveSurfaces != null) {
            liveSurfaces.add(surfaceId);
        }
        Long prevSig = surfaceSigs.get(surfaceId);
        Long prevRev = surfaceRevs.get(surfaceId);
        if (prevSig != null && prevSig == contentSig && prevRev != null) {
            return prevRev;
        }
        long next = (prevRev == null ? 0L : prevRev) + 1L;
        surfaceSigs.put(surfaceId, contentSig);
        surfaceRevs.put(surfaceId, next);
        return next;
    }

    private boolean needsMesh(long gid, long sig) {
        Long prev = meshRevs.get(gid);
        if (prev != null && prev == sig) {
            return false;
        }
        meshRevs.put(gid, sig);
        return true;
    }

    // ==================== Misc Pure Helpers ====================

    private static boolean isDoorOpen(Map<String, String> props, Optional<DoorCellData> doorData) {
        if (props.containsKey("open")) {
            return "true".equalsIgnoreCase(props.get("open"));
        }
        return doorData.map(DoorCellData::open).orElse(false);
    }

    private static boolean isObjEndFaceOpen(Map<String, String> props, Optional<StationDeviceCellData> devData) {
        if (props.containsKey("open")) {
            return "true".equalsIgnoreCase(props.get("open"));
        }
        return devData.map(StationDeviceCellData::isDoorOpen).orElse(false);
    }

    private static Face parseFace(String raw) {
        if (raw == null) return Face.NORTH;
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "south" -> Face.SOUTH;
            case "east" -> Face.EAST;
            case "west" -> Face.WEST;
            case "up" -> Face.UP;
            case "down" -> Face.DOWN;
            default -> Face.NORTH;
        };
    }

    private static Vec outwardVector(Face facing) {
        return switch (facing) {
            case SOUTH -> new Vec(0.0, 0.0, 1.0);
            case EAST -> new Vec(1.0, 0.0, 0.0);
            case WEST -> new Vec(-1.0, 0.0, 0.0);
            default -> new Vec(0.0, 0.0, -1.0);
        };
    }

    private static Vec rotatedBlockPoint(Cell cell, Face facing, Vec northLocal) {
        Vec p = InterCarriageVisualEmitter.blockFacingTransform(facing).transformPosition(northLocal);
        return new Vec(cell.x() + p.x(), cell.y() + p.y(), cell.z() + p.z());
    }

    private static String cellKey(Cell cell) {
        return cell.x() + "," + cell.y() + "," + cell.z();
    }

    private static String cellUnderscoreKey(Cell cell) {
        return cell.x() + "_" + cell.y() + "_" + cell.z();
    }

    /**
     * Emits a dynamic child group for a running carriage's {@code StandaloneBogeyBlock} top bolster
     * (and separate EMU floor plate when applicable) using {@code carriageView = true} so the bolster
     * stays anchored on the bogey across live floorHeight, longitudinal, and reversed adjustments
     * instead of being baked at {@code ModelData.EMPTY} onto the carriage floor.
     */
    private void emitStandaloneBogeyTop(
            UUID carId,
            long bodyGid,
            Cell cell,
            String cKey,
            BlockStateData b,
            Map<String, String> props,
            Set<Long> liveChildren,
            RenderSubmission.Builder builder) {
        BogeyCellData data = b.payloadAs(BogeyCellData.class).orElse(null);
        String bogeyId = (data != null && !data.bogeyTypeId().isBlank())
                ? data.bogeyTypeId()
                : BogeyRenderEmitter.normalizeKey(b.blockId().path());
        int floorHeight = data != null ? data.floorHeight() : BogeyTuning.DEFAULT_HEIGHT;
        int longitudinal = data != null ? data.longitudinal() : 0;
        boolean reversed = data != null && data.reversed();
        boolean xAxis = "x".equalsIgnoreCase(props.get("axis"));
        boolean headMounted = "true".equalsIgnoreCase(props.get("head_mounted"))
                || (data != null && data.headMounted());

        BogeyRenderEmitter.BogeyTopPlacement tp = BogeyRenderEmitter.computeTopPlacement(
                bogeyId, floorHeight, longitudinal, headMounted, xAxis, true, reversed);
        String baseGeom = CarriageRenderEmitter.blockStateGeometryId(b);
        Vec bo = tp.bolsterOffset();
        RenderPose bolsterPose;
        if (tp.mirrorAlongAxis()) {
            if (xAxis) {
                bolsterPose = RenderPose.mirrored(
                        new Vec(1.0 + bo.x(), bo.y(), bo.z()), Quat.IDENTITY, true, false, false);
            } else {
                bolsterPose = RenderPose.mirrored(
                        new Vec(bo.x(), bo.y(), 1.0 + bo.z()), Quat.IDENTITY, false, false, true);
            }
        } else {
            bolsterPose = RenderPose.translated(bo.x(), bo.y(), bo.z());
        }

        List<ModelPartRef> parts = new ArrayList<>(tp.showFloor() ? 2 : 1);
        parts.add(ModelPartRef.of(baseGeom + BOGEY_BOLSTER_SUFFIX, "cutout", bolsterPose));
        if (tp.showFloor()) {
            Vec fo = tp.floorOffset();
            parts.add(ModelPartRef.of(baseGeom + BOGEY_FLOOR_SUFFIX, "cutout",
                    RenderPose.translated(fo.x(), fo.y(), fo.z())));
        }

        long gid = ActionGroupId.forMovingPart(carId, "bogeytop:" + cKey);
        liveChildren.add(gid);
        long rev = nextRev(gid, Objects.hash(baseGeom, bogeyId, floorHeight, longitudinal, reversed, xAxis, headMounted));
        builder.addGroup(new ActionGroupFrame(
                gid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART, rev,
                RenderPose.translated(cell.x(), cell.y(), cell.z()),
                Optional.empty(), parts, InstanceParams.DEFAULT));
    }

    /**
     * Emits only the bolster (never a duplicate floor plate, since the host block IS the floor) for a
     * {@link BogeyAttachmentPayload} bound to an arbitrary floor block cell.
     */
    private void emitAttachedBogeyBolster(
            UUID carId,
            long bodyGid,
            BogeyAttachmentPayload bp,
            Set<Long> liveChildren,
            RenderSubmission.Builder builder) {
        Cell cell = bp.anchorCell();
        BogeyCellData data = bp.bogey();
        String bogeyId = data.bogeyTypeId().isBlank() ? "hexie:cw2" : data.bogeyTypeId();
        boolean xAxis = bp.xAxis();
        BlockStateData synthetic = BogeySupportResolver.effectiveAttachedBogeyState(data, xAxis, null);
        String baseGeom = CarriageRenderEmitter.blockStateGeometryId(synthetic);
        BogeyRenderEmitter.BogeyTopPlacement tp = BogeyRenderEmitter.computeTopPlacement(
                bogeyId, data.floorHeight(), data.longitudinal(), false, xAxis, true, data.reversed());
        Vec bo = tp.bolsterOffset();
        RenderPose bolsterPose;
        if (tp.mirrorAlongAxis()) {
            if (xAxis) {
                bolsterPose = RenderPose.mirrored(
                        new Vec(1.0 + bo.x(), bo.y(), bo.z()), Quat.IDENTITY, true, false, false);
            } else {
                bolsterPose = RenderPose.mirrored(
                        new Vec(bo.x(), bo.y(), 1.0 + bo.z()), Quat.IDENTITY, false, false, true);
            }
        } else {
            bolsterPose = RenderPose.translated(bo.x(), bo.y(), bo.z());
        }
        String cKey = cellKey(cell);
        long gid = ActionGroupId.forMovingPart(carId, "bogeyatt:" + cKey);
        liveChildren.add(gid);
        long rev = nextRev(gid, Objects.hash(baseGeom, bogeyId, data.floorHeight(), data.longitudinal(), data.reversed(), xAxis));
        builder.addGroup(new ActionGroupFrame(
                gid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART, rev,
                RenderPose.translated(cell.x(), cell.y(), cell.z()),
                Optional.empty(),
                List.of(ModelPartRef.of(baseGeom + BOGEY_BOLSTER_SUFFIX, "cutout", bolsterPose)),
                InstanceParams.DEFAULT));
    }

    private static String shortId(UUID id) {
        return id.toString();
    }
}
