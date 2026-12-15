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
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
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
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;
import willow.train.hexie.consist.sync.SyncClientCache.PatchImpact;
import willow.train.hexie.consist.sync.SyncMessage.CellPatch;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintModelCache;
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
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.coupler.CouplerRegistry;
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
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.DmiState;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter;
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

        default boolean simple(UUID carriageId, Cell cell, BlockStateData state) {
            return state.payloadAs(ConsoleCellData.class).map(ConsoleCellData::simple).orElse(false);
        }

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

        default boolean hasWorkbenchTexture(String hash) { return hasTexture(hash); }

        default boolean hasDecalTexture(String hash) { return hasTexture(hash); }

        WorkbenchMeshData meshForHash(String hash);

        long assetGeneration();

        /** A train may retain its cached geometry until one of its own missing assets arrives. */
        default AssetAvailability trackMissing(java.util.function.Consumer<String> missing,
                                               java.util.function.LongSupplier revision) {
            return this;
        }

        /**
         * Returns the Channel B {@link DynamicTextureSpec} for {@code (textureId, hash)}, or {@code null}
         * if the texture is not yet loaded. Implementations may inspect {@code textureId} prefixes
         * ({@code "paint:sm_"} / {@code "paint:sm_tr_"}) to emit specular-alpha normalized specs via
         * {@link CustomSceneEmitter#buildWorkbenchSmoothTextureSpec}.
         */
        DynamicTextureSpec textureSpec(String textureId, String hash);

        /**
         * Live renderer's read-only view. Its identity changes on removal, replacement or reset.
         * Standalone submissions have no such guarantee and always include their own textures.
         */
        default Map<String, DynamicTextureSpec> retainedPaintTextures() { return null; }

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

    // These leaves switch authored blockstate models. Keep each half out of the static carriage batch.
    private static final Set<String> BLOCKSTATE_DOORS = Set.of(
            "marshalled_25_door", "original_25b_door", "original_25g_door", "original_25k_door", "original_25t_door",
            "carriage25g_folding_door", "isolation_door_25bg", "ss7d_door", "hxd3d_cab_door",
            "df11g_cab_door", "df11g_equip_room_door");

    public static boolean isBlockStateDoor(String path) {
        return path != null && BLOCKSTATE_DOORS.contains(path);
    }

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

    private record WorkbenchCouplerArm(
            String rootId,
            Face facing,
            Vec pivotInCarBody,
            Vec contactInCarBody,
            double length) {}

    private record DynamicCellEntry(
            Cell cell,
            String cellKey,
            BlockStateData state,
            Face facing,
            CatalogArm arm,
            WorkbenchCouplerArm wbCoupler) {
        DynamicCellEntry(Cell cell, String cellKey, BlockStateData state, Face facing, CatalogArm arm) {
            this(cell, cellKey, state, facing, arm, null);
        }
    }

    private record WorkbenchLampPartMeta(String geomId, WorkbenchModels.LampMode mode, float intensity) {}

    private record WorkbenchSplitMeta(boolean hasNormal, List<WorkbenchLampPartMeta> lamps) {}

    // The fixed headstock stays in the body mesh. Its moving hook uses the native blockstate model.
    private record CatalogArm(CouplerCatalog.ResolvedDefinition definition, Vec pivot, Vec contact,
                              List<ModelPartRef> parts) {
        static CatalogArm of(CouplerCatalog.ResolvedDefinition def, BlockStateData source) {
            var p = def.axis();
            var c = def.complete();
            var offset = def.movingOffset();
            Vec pivot = new Vec(.5 + p.x(), .5 + c.y(), .5 + p.z());
            var localPose = RenderPose.translated(offset.x() - pivot.x(), offset.y() - pivot.y(), offset.z() - pivot.z());
            var part = ModelPartRef.of(CarriageRenderEmitter.blockStateGeometryId(def.movingState()), "cutout", localPose);
            Vec contact = new Vec(.5 + c.x(), .5 + c.y(), .5 + c.z());
            var adapter = CouplerCatalog.instance().adapter(source);
            if (adapter == null || adapter.otherModel(def.model()) == null) {
                return new CatalogArm(def, pivot, contact, List.of(part));
            }
            List<ModelPartRef> parts = new ArrayList<>();
            parts.add(part);
            parts.addAll(CouplerRenderEmitter.emitAdapterStack(adapter, def.model(),
                    Mat4.translation(contact.subtract(pivot)), 0));
            var offsetFromHook = adapter.offsetFrom(def.model());
            return new CatalogArm(def, pivot, contact.add(new Vec(offsetFromHook.x(), offsetFromHook.y(),
                    offsetFromHook.z())), List.copyOf(parts));
        }

        double length() { return pivot.subtract(contact).length(); }
    }

    private record DynamicCellIndex(
            Map<Cell, BlockStateData> sourceCells,
            List<DynamicCellEntry> dynamicCells,
            List<DynamicCellEntry> tickableCells,
            List<DynamicCellEntry> couplerAndEndFaceCells,
            double cellsFloorOffset,
            boolean hasLiveDisplayCandidate,
            Object catalogSnapshot) {}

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
        boolean hasCouplerNode;
        boolean hasDirLamp;
        boolean lastLeading;
        WorkbenchModels.SceneConfig wbCfg;
        WorkbenchAssets wbAssets;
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

    /** Static carriage parts merged directly into the carriage's single {@code bodyGid} renderer group. */
    public record CarriageRigidMerge(List<ModelPartRef> parts, long signature) {
        public static final CarriageRigidMerge EMPTY = new CarriageRigidMerge(List.of(), 0L);
    }

    private static final class CachedCarriageRigidBundle {
        final Map<Cell, BlockStateData> cellsRef;
        final List<CarriageAttachmentsMsg.AttachmentEntry> attachmentsRef;
        final long bodyGid;
        final long assetGen;
        final double floorOffset;
        final CarriageRigidMerge merge;
        final long stickeredPaintGid;
        final ActionGroupFrame stickeredPaintFrame;
        final List<OpeningCutoutSubmission> stickeredPaintOpenings;
        final boolean needBaseDefaults;
        final boolean needRoofDefaults;
        final boolean needOmniDefaults;
        final List<String> paintHashes;
        final List<String> wbHashes;
        final List<DynamicCellEntry> nonRigidCells;
        private Map<String, DynamicTextureSpec> confirmedTextures;

        void queueTextures(AssetAvailability assets, Map<String, DynamicTextureSpec> sink, boolean live) {
            if (!needBaseDefaults && paintHashes.isEmpty() && wbHashes.isEmpty()) return;
            var retained = live ? assets.retainedPaintTextures() : null;
            if (retained != null && retained == confirmedTextures) return;

            // Only acknowledge textures actually accepted by the renderer. A submission can be skipped.
            var requested = retained == null ? sink : new LinkedHashMap<String, DynamicTextureSpec>();
            if (needBaseDefaults) {
                queueBuiltinDefaultTextures(assets, requested, needRoofDefaults, needOmniDefaults);
            }
            for (String hash : paintHashes) queueTexture("paint:" + hash, hash, assets, requested);
            for (String hash : wbHashes) {
                queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(hash, false), hash, assets, requested);
                queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(hash, true), hash, assets, requested);
            }
            if (retained == null) return;
            int expected = paintHashes.size() + 2 * wbHashes.size() + (needBaseDefaults ? 2 : 0)
                    + (needRoofDefaults ? RoofPaintSlot.values().length : 0)
                    + (needOmniDefaults ? PaintFace.values().length : 0);
            boolean complete = requested.size() == expected;
            for (var spec : requested.values()) {
                var current = retained.get(spec.textureId());
                if (current != null && current.revision() == spec.revision()) continue;
                sink.putIfAbsent(spec.textureId(), spec);
                complete = false;
            }
            if (complete) confirmedTextures = retained;
        }

        CachedCarriageRigidBundle(
                Map<Cell, BlockStateData> cellsRef,
                List<CarriageAttachmentsMsg.AttachmentEntry> attachmentsRef,
                long bodyGid,
                long assetGen,
                double floorOffset,
                List<ModelPartRef> rigidParts,
                long rigidSig,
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
            this.merge = rigidParts.isEmpty() ? CarriageRigidMerge.EMPTY : new CarriageRigidMerge(rigidParts, rigidSig);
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
        boolean hasActiveInterp;
        long[] childGids = new long[0];
        ActionGroupFrame[] frames = new ActionGroupFrame[0];
    }

    private boolean tickInterpEnabled;

    public void setTickInterpolationMode(boolean enabled) {
        this.tickInterpEnabled = enabled;
    }

    /**
     * Resolves all static rigid carriage attachments (FreePlace, unstickered FreePaint, static workbench roots,
     * static door frames, SS7D side plates, static coupler bases, bogey bolsters) so {@link ConsistVisualOrchestrator}
     * merges them directly into the carriage's single {@code bodyGid} renderer group (eliminating {@code rigid_attach}).
     */
    public CarriageRigidMerge resolveCarriageRigidParts(
            UUID carId,
            long bodyGid,
            Map<Cell, BlockStateData> cells,
            List<CarriageAttachmentsMsg.AttachmentEntry> attachments,
            AssetAvailability assets,
            RenderSubmission.Builder builder) {
        if (carId == null || bodyGid == ActionGroupFrame.ROOT_PARENT || cells == null || cells.isEmpty()) {
            return CarriageRigidMerge.EMPTY;
        }
        AssetAvailability safeAssets = assets != null ? assets : AssetAvailability.EMPTY;
        List<CarriageAttachmentsMsg.AttachmentEntry> safeAtt = attachments != null ? attachments : List.of();
        CachedCarriageAttachments parsedAtt = resolveCachedAttachments(carId, safeAtt);
        DynamicCellIndex cellIndex = indexForCarriage(carId, cells);
        double carriageFloorOffset = Double.isFinite(parsedAtt.attachedBogeyFloorOffset)
                ? parsedAtt.attachedBogeyFloorOffset
                : cellIndex.cellsFloorOffset();
        CachedCarriageRigidBundle rigid = resolveOrBuildRigidBundle(
                carId, shortId(carId), bodyGid, cells, safeAtt, cellIndex,
                parsedAtt, carriageFloorOffset, safeAssets, builder);
        return rigid.merge;
    }

    private record CachedPartnerEntry(TrainComposition composition, String path, Face facing,
                                      RenderPose ownPose, RenderPose partnerPose,
                                      Map<Cell, BlockStateData> partnerCells, CoupledPartner result) {}

    private final Map<Long, CachedStaticAttachment> staticAttachmentCache = new HashMap<>();
    private final Map<UUID, CachedCarriageAttachments> attachmentsCacheByCarriage = new HashMap<>();
    private final Map<UUID, CachedCarriageRigidBundle> rigidBundleByCarriage = new HashMap<>();
    private final Map<UUID, CachedCarriageStaticSignage> staticSignageByCarriage = new HashMap<>();
    private final Map<Long, CachedAnimFrames> animFramesCache = new HashMap<>();
    private final Map<Long, CachedPartnerEntry> partnerCache = new HashMap<>();
    private final Set<String> emittedSharedProceduralGeomIds = new HashSet<>();
    private final PaintModelCache paintModels = new PaintModelCache();
    private final Map<String, WorkbenchSplitMeta> workbenchSplitMetaCache = new HashMap<>();
    private final Map<UUID, Set<Long>> tickGroupsByCarriage = new HashMap<>();
    private final Map<UUID, Set<String>> surfaceIdsByCarriage = new HashMap<>();

    public CarriageDynamicVisualEmitter() {}

    /**
     * Invalidates cached static carriage signage surfaces &amp; content signatures (while preserving
     * monotonic {@link #surfaceRevs}) so font or resource-pack reloads rebuild layouts cleanly.
     */
    public void invalidateStaticSignage() {
        staticSignageByCarriage.clear();
        cachedSurfaces.clear();
        surfaceSigs.clear();
    }

    public void clear() {
        cellIndexByCarriage.clear();
        cachedSurfaces.clear();
        staticAttachmentCache.clear();
        attachmentsCacheByCarriage.clear();
        rigidBundleByCarriage.clear();
        staticSignageByCarriage.clear();
        animFramesCache.clear();
        partnerCache.clear();
        emittedSharedProceduralGeomIds.clear();
        paintModels.clear();
        workbenchSplitMetaCache.clear();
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
                || isBlockStateDoor(p)
                || isStandaloneCouplerPath(p);
    }

    /** True for built-in or addon standalone bogey top blocks (excluding CRH2A integrated head roots). */
    public static boolean isStandaloneBogeyBlock(BlockStateData b) {
        if (b == null || b.isAir()) return false;
        if (BogeySupportResolver.isBuiltinBogeyBlock(b.blockId())) return true;
        return b.payloadAs(BogeyCellData.class).isPresent()
                && !BogeySupportResolver.isCrh2aHeadRoot(b);
    }

    /** Only reuse the structural snapshot when every changed cell keeps its static geometry. */
    public static PatchImpact patchImpact(CarriageBody<?> before, CellPatch patch) {
        if (before == null || before.contentRevision() != patch.baseRevision()) return PatchImpact.STRUCTURE;
        PatchImpact impact = PatchImpact.ANIMATION;
        for (var change : patch.changes()) {
            var old = before.cells().get(change.cell());
            var next = change.block().orElse(null);
            if (old == null || next == null || !old.blockId().equals(next.blockId())) return PatchImpact.STRUCTURE;
            if (old.equals(next)) continue;
            if (!old.blockId().isHexie()) return PatchImpact.STRUCTURE;
            String path = old.blockId().path();
            boolean sameProps = old.properties().equals(next.properties());
            if (path.endsWith("_driving_console") && sameProps
                    && (next.payloadAs(ConsoleCellData.class).isPresent() || next.payload().isEmpty())) {
                continue;
            }
            if (!sameProps && (!next.properties().containsKey("open")
                    || !old.withProperty("open", next.properties().get("open")).properties().equals(next.properties()))) {
                return PatchImpact.STRUCTURE;
            }
            if (isCustomRenderedDoorPath(path) || isBlockStateDoor(path)) {
                var a = old.payloadAs(DoorCellData.class).orElse(DoorCellData.DEFAULT);
                var b = next.payloadAs(DoorCellData.class).orElse(DoorCellData.DEFAULT);
                if (a.passengerFrame() != b.passengerFrame() || a.reverseSlide() != b.reverseSlide()) {
                    return PatchImpact.STRUCTURE;
                }
            } else if (isStandaloneCouplerPath(path) || EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)) {
                var a = old.payloadAs(CouplerCellData.class).orElse(CouplerCellData.EMPTY);
                var b = next.payloadAs(CouplerCellData.class).orElse(CouplerCellData.EMPTY);
                if (!a.adapter().equals(b.adapter()) || !a.endFace25g().equals(b.endFace25g())) return PatchImpact.STRUCTURE;
            } else if ("model_workbench".equals(path)) {
                var a = old.payloadAs(ModelWorkbenchCellData.class).orElse(null);
                var b = next.payloadAs(ModelWorkbenchCellData.class).orElse(null);
                if (a == null || b == null || a.version() != b.version() || !a.roots().equals(b.roots())
                        || !a.spawnedColliderOffsets().equals(b.spawnedColliderOffsets())) return PatchImpact.STRUCTURE;
                if (a.doorOpen() != b.doorOpen()) impact = PatchImpact.ANIMATION_AND_COLLISION;
            } else if ("model_workbench_collider".equals(path) || "ss7d_head".equals(path)) {
                if (!old.payload().equals(next.payload())) return PatchImpact.STRUCTURE;
            } else if (!"crh1a_head".equals(path)) {
                return PatchImpact.STRUCTURE;
            }
            if (!sameProps) impact = PatchImpact.ANIMATION_AND_COLLISION;
        }
        return impact;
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
        // Automatic belongs to this desk. A cached CTCS2 readout or a sequence number
        // in HandlePositions must never override the saved mode before the first sync.
        return HandleState.fromCabState(CabServerSessionManager.fromConsoleCellData(data, kind), kind);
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

    private static boolean hasTopLevelDoorRoot(WorkbenchModels.SceneConfig cfg) {
        if (cfg == null || cfg.roots().isEmpty()) return false;
        for (WorkbenchModels.Node root : cfg.roots()) {
            if (root != null && root.nodeType() == WorkbenchModels.NodeType.DOOR) return true;
        }
        return false;
    }

    private static boolean hasNestedDoorNode(WorkbenchModels.SceneConfig cfg) {
        if (cfg == null || cfg.roots().isEmpty()) return false;
        for (WorkbenchModels.Node root : cfg.roots()) {
            if (root == null) continue;
            for (WorkbenchModels.Node child : root.children()) {
                if (hasDoorNodeSceneRecursive(child, 1)) return true;
            }
        }
        return false;
    }

    private static boolean hasTopLevelCouplerRoot(WorkbenchModels.SceneConfig cfg) {
        if (cfg == null || cfg.roots().isEmpty()) return false;
        for (WorkbenchModels.Node root : cfg.roots()) {
            if (root != null && root.visible() && root.nodeType() == WorkbenchModels.NodeType.COUPLER) return true;
        }
        return false;
    }

    private static boolean hasVisibleStaticRoots(WorkbenchModels.SceneConfig cfg, boolean includeCouplers) {
        if (cfg == null || cfg.roots().isEmpty()) return false;
        for (WorkbenchModels.Node root : cfg.roots()) {
            if (root == null || !root.visible()) continue;
            WorkbenchModels.NodeType nt = root.nodeType();
            if (nt == WorkbenchModels.NodeType.DOOR) continue;
            if (nt == WorkbenchModels.NodeType.COUPLER && !includeCouplers) continue;
            return true;
        }
        return false;
    }

    private static long workbenchStaticSignature(WorkbenchModels.SceneConfig cfg, boolean includeCouplers) {
        long h = 31L + (cfg != null ? cfg.version() : 0);
        if (cfg != null) {
            for (WorkbenchModels.Node root : cfg.roots()) {
                if (root == null || !root.visible()) continue;
                WorkbenchModels.NodeType nt = root.nodeType();
                if (nt == WorkbenchModels.NodeType.DOOR) continue;
                if (nt == WorkbenchModels.NodeType.COUPLER && !includeCouplers) continue;
                h = h * 31L + root.renderSignature();
            }
        }
        return h;
    }

    private WorkbenchSplitMeta resolveWorkbenchSplitMeta(
            RenderSubmission.Builder builder,
            String baseGeomId,
            AssetAvailability assets,
            java.util.function.Supplier<CustomSceneEmitter.WorkbenchSplitMeshes> supplier) {
        WorkbenchSplitMeta cached = workbenchSplitMetaCache.get(baseGeomId);
        if (cached != null) {
            return cached;
        }
        CustomSceneEmitter.WorkbenchSplitMeshes split = supplier.get();
        boolean hasNormal = split.normalMesh() != null && !split.normalMesh().isEmpty();
        if (hasNormal && emittedSharedProceduralGeomIds.add(baseGeomId)
                && !assets.hasCompiledGeometry(baseGeomId, 1L)) {
            builder.addProceduralMesh(split.normalMesh());
        }
        List<CustomSceneEmitter.WorkbenchLampBucket> buckets = split.lampBuckets();
        List<WorkbenchLampPartMeta> lampMetas;
        if (buckets.isEmpty()) {
            lampMetas = List.of();
        } else {
            List<WorkbenchLampPartMeta> list = new ArrayList<>(buckets.size());
            for (int i = 0, n = buckets.size(); i < n; i++) {
                CustomSceneEmitter.WorkbenchLampBucket b = buckets.get(i);
                if (b == null || b.mesh() == null || b.mesh().isEmpty()) continue;
                String lampGeomId = b.mesh().geometryId();
                if (emittedSharedProceduralGeomIds.add(lampGeomId)
                        && !assets.hasCompiledGeometry(lampGeomId, 1L)) {
                    builder.addProceduralMesh(b.mesh());
                }
                list.add(new WorkbenchLampPartMeta(lampGeomId, b.mode(), b.intensity()));
            }
            lampMetas = list.isEmpty() ? List.of() : List.copyOf(list);
        }
        WorkbenchSplitMeta meta = new WorkbenchSplitMeta(hasNormal, lampMetas);
        workbenchSplitMetaCache.put(baseGeomId, meta);
        return meta;
    }

    private static List<ModelPartRef> buildWorkbenchPartRefs(
            String baseGeomId,
            WorkbenchSplitMeta meta,
            RenderPose partPose,
            boolean isCarriage,
            boolean isLeading) {
        if (meta == null) return List.of();
        List<WorkbenchLampPartMeta> lamps = meta.lamps();
        if (lamps.isEmpty()) {
            return meta.hasNormal()
                    ? List.of(ModelPartRef.of(baseGeomId, "solid", partPose))
                    : List.of();
        }
        List<ModelPartRef> parts = new ArrayList<>((meta.hasNormal() ? 1 : 0) + lamps.size());
        if (meta.hasNormal()) {
            parts.add(ModelPartRef.of(baseGeomId, "solid", partPose));
        }
        for (int i = 0, n = lamps.size(); i < n; i++) {
            WorkbenchLampPartMeta lm = lamps.get(i);
            boolean lit = !isCarriage
                    || lm.mode() == WorkbenchModels.LampMode.ALWAYS
                    || (lm.mode() == WorkbenchModels.LampMode.HEADLIGHT ? isLeading : !isLeading);
            InstanceParams params = lit
                    ? InstanceParams.DEFAULT
                            .withEmissive(true)
                            .withLightOverrides(15, 15)
                            .withShaderParams(Map.of("emissive", lm.intensity()))
                    : InstanceParams.DEFAULT;
            parts.add(new ModelPartRef(lm.geomId(), "solid", partPose, params));
        }
        return List.copyOf(parts);
    }

    private static boolean isWorkbenchCellLeading(
            Cell cell,
            Face blockFacing,
            int travelSign,
            Quat carriageWorldRot,
            Vec worldVelocity) {
        Vec localOutward = (blockFacing == Face.NORTH || blockFacing == Face.SOUTH)
                ? outwardVector(blockFacing)
                : new Vec(0.0, 0.0, cell.z() <= 0 ? -1.0 : 1.0);
        if (worldVelocity != null && carriageWorldRot != null) {
            double spd = Math.hypot(worldVelocity.x(), worldVelocity.z());
            if (spd > 1e-3) {
                Vec worldDir = carriageWorldRot.normalize().rotate(localOutward);
                return (worldDir.x() * worldVelocity.x() + worldDir.z() * worldVelocity.z()) >= 0.0;
            }
        }
        double forwardZ = travelSign >= 0 ? -1.0 : 1.0;
        return localOutward.z() * forwardZ >= 0.0;
    }

    /** Resolve meshes and textures by their actual roles. A pending mesh is EMPTY, not null.
     * Use one snapshot for both the geometry key and the triangles, even during async decode. */
    public static final class WorkbenchAssets {
        private final Map<String, WorkbenchMeshData> meshes = new LinkedHashMap<>();
        private final Map<String, Boolean> textures = new LinkedHashMap<>();
        final List<String> textureHashes;
        final long readyMask;
        final boolean complete;

        public WorkbenchAssets(WorkbenchModels.SceneConfig cfg, AssetAvailability assets, boolean staticOnly) {
            for (var root : cfg.roots()) {
                if (!staticOnly || root.nodeType() == WorkbenchModels.NodeType.STATIC) collect(root, 0, assets);
            }
            textureHashes = List.copyOf(textures.keySet());
            // Distinguish the old mixed image/mesh keys, which could contain incomplete geometry.
            long signature = 0x5742L;
            boolean ready = true;
            for (var mesh : meshes.values()) {
                boolean loaded = !mesh.isEmpty();
                signature = signature * 31 + (loaded ? 1 : 0);
                ready &= loaded;
            }
            signature = signature * 31 + 2;
            for (boolean loaded : textures.values()) {
                signature = signature * 31 + (loaded ? 1 : 0);
                ready &= loaded;
            }
            readyMask = signature;
            complete = ready;
        }

        private void collect(WorkbenchModels.Node node, int depth, AssetAvailability assets) {
            if (node == null || !node.visible() || depth > WorkbenchModels.Node.MAX_DEPTH) return;
            String hash = node.meshHash();
            if (!node.group() && !hash.isEmpty() && !WorkbenchModels.Node.BUILTIN_CUBE_HASH.equals(hash)
                    && !meshes.containsKey(hash)) {
                WorkbenchMeshData mesh = assets.meshForHash(hash);
                meshes.put(hash, mesh != null ? mesh : WorkbenchMeshData.EMPTY);
                if (mesh != null) {
                    for (String texture : mesh.referencedTextureHashes()) {
                        textures.computeIfAbsent(texture, assets::hasWorkbenchTexture);
                    }
                }
            }
            if (!node.textureHash().isEmpty()) textures.computeIfAbsent(node.textureHash(), assets::hasWorkbenchTexture);
            for (var child : node.children()) collect(child, depth + 1, assets);
        }

        public List<String> textureHashes() { return textureHashes; }
        public WorkbenchMeshData meshForHash(String hash) { return meshes.getOrDefault(hash, WorkbenchMeshData.EMPTY); }
        public boolean hasTexture(String hash) { return Boolean.TRUE.equals(textures.get(hash)); }
    }

    private static String kinematicCoMovingKey(String geometryId) {
        if (geometryId == null || geometryId.isEmpty()) return "";
        if (CouplerRenderEmitter.JANNEY_BODY.equals(geometryId)
                || CouplerRenderEmitter.JANNEY_BODY_PIN.equals(geometryId)
                || CouplerRenderEmitter.JANNEY_KNUCKLE_PIN.equals(geometryId)) {
            return "hexie:janney_arm_rigid";
        }
        if (geometryId.endsWith("_body")) {
            return geometryId.substring(0, geometryId.length() - 5);
        }
        if (geometryId.endsWith("_glass")) {
            return geometryId.substring(0, geometryId.length() - 6);
        }
        return geometryId;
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

    /** Static door frame parts ONLY (CRH1A &amp; CRH2A passenger/wide frames) for rigid carriage/world batching. */
    public static List<ModelPartRef> emitDoorFrameParts(String path, Face facing, boolean leftSide,
                                                        boolean hasPassengerFrame) {
        if (path == null) return List.of();
        Face safeFacing = facing != null ? facing : Face.NORTH;
        if ("crh1a_psg_door".equals(path)) {
            return DoorRenderEmitter.emitCrh1aDoorFrame(safeFacing, !leftSide);
        }
        if ("crh2a_passenger_door_wide".equals(path)) {
            return DoorRenderEmitter.emitCrh2aDoorFrame(DoorKinematics.Crh2DoorType.WIDE_PASSENGER,
                    safeFacing, leftSide, hasPassengerFrame);
        }
        if ("crh2a_passenger_door".equals(path)) {
            return DoorRenderEmitter.emitCrh2aDoorFrame(DoorKinematics.Crh2DoorType.PASSENGER,
                    safeFacing, leftSide, hasPassengerFrame);
        }
        return List.of();
    }

    /** Moving door leaf parts ONLY (excludes static frames so frames stay in rigid groups and never merge/split at progress=0). */
    public static List<ModelPartRef> emitDoorLeafParts(String path, Face facing, boolean leftSide,
                                                       boolean reverseSlide, float progress) {
        if (path == null) return List.of();
        Face safeFacing = facing != null ? facing : Face.NORTH;
        if ("crh1a_psg_door".equals(path)) {
            return DoorRenderEmitter.emitCrh1aDoorLeaf(safeFacing, !leftSide, progress);
        }
        if ("crh2a_passenger_door_wide".equals(path)) {
            return DoorRenderEmitter.emitCrh2aDoorLeaf(DoorKinematics.Crh2DoorType.WIDE_PASSENGER,
                    safeFacing, leftSide, reverseSlide, progress);
        }
        if ("crh2a_passenger_door".equals(path)) {
            return DoorRenderEmitter.emitCrh2aDoorLeaf(DoorKinematics.Crh2DoorType.PASSENGER,
                    safeFacing, leftSide, reverseSlide, progress);
        }
        if ("crh2a_cab_door".equals(path)) {
            return DoorRenderEmitter.emitCrh2aDoorLeaf(DoorKinematics.Crh2DoorType.CAB,
                    safeFacing, leftSide, false, progress);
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
        tickCarriageAnimations(trainId, carId, bodyPose, body.cells(), nowTick, rainProbe, handleLookup, body.layout().cells());
    }

    /**
     * Advances ALL 20 Hz carriage animation state machines ONCE per client logic tick:
     * doors (discrete 100-tick EMU &amp; continuous linear), OBJ end-faces, couplers, 25G end doors,
     * CRH1A nose covers, CR200J fairings &amp; wipers, SS7D rain-probed dual wipers, driving console
     * handle smoothers, and {@code model_workbench} keyframed doors ({@code D3-05}).
     */
    private DynamicCellIndex indexForCarriage(UUID carId, Map<Cell, BlockStateData> cells) {
        if (cells == null || cells.isEmpty()) {
            return new DynamicCellIndex(Map.of(), List.of(), List.of(), List.of(), 0.0, false, null);
        }
        DynamicCellIndex cached = cellIndexByCarriage.get(carId);
        var catalog = CouplerCatalog.instance();
        if (cached != null && cached.sourceCells() == cells && cached.catalogSnapshot() == catalog.definitions()) {
            return cached;
        }
        if (cached != null && cached.catalogSnapshot() != catalog.definitions()) {
            rigidBundleByCarriage.remove(carId);
            partnerCache.clear();
        }
        List<DynamicCellEntry> dynamics = new ArrayList<>(Math.min(32, cells.size()));
        List<DynamicCellEntry> tickables = new ArrayList<>(Math.min(16, cells.size()));
        List<DynamicCellEntry> couplers = new ArrayList<>(4);
        double floorOffset = 0.0;
        boolean foundFloorOffset = false;
        boolean hasLiveDisplayCandidate = false;
        for (Map.Entry<Cell, BlockStateData> entry : cells.entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData b = entry.getValue();
            if (b == null || b.isAir()) continue;
            if (!hasLiveDisplayCandidate && "hexie".equals(b.blockId().namespace())) {
                String dp = b.blockId().path();
                if (dp.endsWith("_driving_console") || dp.contains("display") || dp.contains("pis")
                        || dp.contains("sign") || isLivePisCell(dp, b.properties())) {
                    hasLiveDisplayCandidate = true;
                }
            }
            if (!foundFloorOffset && b.payload().isPresent()) {
                Optional<BogeyCellData> bd = b.payloadAs(BogeyCellData.class);
                if (bd.isPresent()) {
                    floorOffset = bd.get().floorHeightOffset();
                    foundFloorOffset = true;
                }
            }
            boolean standaloneBogey = isStandaloneBogeyBlock(b);
            if (!standaloneBogey && !"hexie".equals(b.blockId().namespace())) {
                var def = catalog.resolveExternal(b).orElse(null);
                if (def != null) {
                    var entryHook = new DynamicCellEntry(cell, cellKey(cell), b, def.direction(), CatalogArm.of(def, b));
                    couplers.add(entryHook);
                    dynamics.add(entryHook);
                }
                continue;
            }
            Map<String, String> props = b.properties();
            String path = b.blockId().path();
            boolean isTickable = false;
            boolean isDynamic = standaloneBogey;
            boolean isCouplerCandidate = !standaloneBogey && isCouplerOrEndFacePath(path);
            if (!standaloneBogey) {
                if (isBlockStateDoor(path)) {
                    isDynamic = true;
                } else if (isCustomRenderedDoorPath(path)) {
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
                        cell, cellKey(cell), b, parseFace(props.get("facing")), null);
                if (isDynamic) {
                    dynamics.add(dce);
                }
                if (isTickable) {
                    tickables.add(dce);
                }
                if (isCouplerCandidate) {
                    couplers.add(dce);
                }
                if ("model_workbench".equals(path)) {
                    Optional<ModelWorkbenchCellData> wbOpt = b.payloadAs(ModelWorkbenchCellData.class);
                    if (wbOpt.isPresent() && wbOpt.get().hasCouplerRoots()) {
                        for (ModelWorkbenchCellData.WorkbenchNode cr : wbOpt.get().couplerRoots()) {
                            if (!cr.visible()) continue;
                            ModelWorkbenchCellData.CouplerSpec cs = cr.couplerSpec() != null
                                    ? cr.couplerSpec() : ModelWorkbenchCellData.CouplerSpec.DEFAULT;
                            Vec pivotInBody = new Vec(
                                    cell.x() + 0.5 + cs.pivotX(),
                                    cell.y() + cs.pivotY(),
                                    cell.z() + 0.5 + cs.pivotZ());
                            Vec contactInBody = new Vec(
                                    cell.x() + 0.5 + cs.contactX(),
                                    cell.y() + cs.contactY(),
                                    cell.z() + 0.5 + cs.contactZ());
                            double armLen = Math.max(0.05, Math.hypot(
                                    contactInBody.x() - pivotInBody.x(),
                                    contactInBody.z() - pivotInBody.z()));
                            Face effFacing = cs.effectiveFacing();
                            WorkbenchCouplerArm arm = new WorkbenchCouplerArm(
                                    cr.id(), effFacing, pivotInBody, contactInBody, armLen);
                            couplers.add(new DynamicCellEntry(cell, cellKey(cell), b, effFacing, null, arm));
                        }
                    }
                }
            }
        }
        DynamicCellIndex built = new DynamicCellIndex(
                cells,
                dynamics.isEmpty() ? List.of() : List.copyOf(dynamics),
                tickables.isEmpty() ? List.of() : List.copyOf(tickables),
                couplers.isEmpty() ? List.of() : List.copyOf(couplers),
                floorOffset,
                hasLiveDisplayCandidate, catalog.definitions());
        cellIndexByCarriage.put(carId, built);
        return built;
    }

    /** Read the existing dynamic cell index once per body revision, in canonical carriage coordinates. */
    List<CouplingEndpoint> huntingCouplers(UUID car, Map<Cell, BlockStateData> cells, CouplerRegistry registry) {
        DynamicCellIndex index = indexForCarriage(car, cells);
        if (index.couplerAndEndFaceCells().isEmpty()) return List.of();
        var endpoints = new ArrayList<CouplingEndpoint>(2);
        for (var entry : index.couplerAndEndFaceCells()) {
            var type = entry.arm() == null ? registry.findType(entry.state().blockId()).orElse(null)
                    : entry.arm().definition().type();
            if (type == null || (entry.facing() != Face.NORTH && entry.facing() != Face.SOUTH)) continue;
            var cell = entry.cell();
            var center = new Point3(cell.x() + .5, cell.y() + .5 - index.cellsFloorOffset(), cell.z() + .5);
            var id = new UUID(car.getMostSignificantBits(), ActionGroupId.forCoupler(car, entry.cellKey()));
            var facing = entry.facing() == Face.NORTH ? CouplingFacing.NORTH : CouplingFacing.SOUTH;
            endpoints.add(new CouplingEndpoint(id, center, facing, type.axis(), type.start(), type.complete(),
                    type.kind(), type.maxExtension(), type.model()));
        }
        return List.copyOf(endpoints);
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
     * and ZERO {@code sectionsVersion++} bucket rebuilds. When state &amp; anchor pose are unchanged,
     * reuses the exact cached {@link ActionGroupFrame} array with ZERO allocations.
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
        // Child frame IDs belong to the renderer. The pose cache itself is keyed by the owner.
        liveChildren.add(baseGid);
        CachedAnimFrames cached = animFramesCache.get(baseGid);
        if (cached != null
                && cached.stateSig == stateSig
                && cached.parentGid == parentGid
                && (cached.anchorPose == anchorPose || cached.anchorPose.equals(anchorPose))) {
            long[] gids = cached.childGids;
            ActionGroupFrame[] frames = cached.frames;
            if (cached.hasActiveInterp) {
                for (int i = 0, n = frames.length; i < n; i++) {
                    ActionGroupFrame f = frames[i];
                    if (f.previousMotionPose().isPresent()) {
                        frames[i] = new ActionGroupFrame(
                                f.groupId(), f.parentGroupId(), f.kind(), f.structureRevision(),
                                f.currentPose(), Optional.empty(), f.parts(), f.groupParams());
                    }
                }
                cached.hasActiveInterp = false;
            }
            for (int i = 0, n = frames.length; i < n; i++) {
                liveChildren.add(gids[i]);
                builder.addGroup(frames[i]);
            }
            return;
        }
        ActionGroupFrame[] prevFrames = (tickInterpEnabled && cached != null && cached.parentGid == parentGid)
                ? cached.frames : null;
        List<ModelPartRef> parts = partsSupplier.get();
        int n = parts.size();
        if (cached == null) {
            cached = new CachedAnimFrames();
            animFramesCache.put(baseGid, cached);
        }
        cached.stateSig = stateSig;
        cached.parentGid = parentGid;
        cached.anchorPose = anchorPose;
        cached.hasActiveInterp = false;
        if (n == 0) {
            cached.childGids = new long[0];
            cached.frames = new ActionGroupFrame[0];
            return;
        }
        // Stable kinematic co-moving layer batching: merge ONLY layers of the SAME rigid piece
        // (e.g. *_body + *_glass sharing identical stem and localPose), NEVER merging two independent
        // moving pieces (left/right fairings, upper/lower nose covers, left/right wipers, door frame vs leaf)
        // whose poses happen to coincide at rest (progress == 0) — eliminating structure()/sectionsVersion++ on motion start!
        List<String> groupKeys = new ArrayList<>(Math.min(4, n));
        List<RenderPose> groupPoses = new ArrayList<>(Math.min(4, n));
        List<List<ModelPartRef>> groupParts = new ArrayList<>(Math.min(4, n));
        for (int i = 0; i < n; i++) {
            ModelPartRef part = parts.get(i);
            String coKey = kinematicCoMovingKey(part.geometryId());
            RenderPose lp = part.localPose();
            int match = -1;
            for (int gi = 0, gn = groupPoses.size(); gi < gn; gi++) {
                if (groupKeys.get(gi).equals(coKey)) {
                    RenderPose existing = groupPoses.get(gi);
                    if (existing == lp || existing.equals(lp)) {
                        match = gi;
                        break;
                    }
                }
            }
            ModelPartRef identityPart = new ModelPartRef(part.geometryId(), part.materialId(), RenderPose.IDENTITY, part.params());
            if (match >= 0) {
                groupParts.get(match).add(identityPart);
            } else {
                groupKeys.add(coKey);
                groupPoses.add(lp);
                List<ModelPartRef> list = new ArrayList<>(2);
                list.add(identityPart);
                groupParts.add(list);
            }
        }
        int gn = groupPoses.size();
        long[] gids = cached.childGids.length == gn ? cached.childGids : new long[gn];
        ActionGroupFrame[] frames = (cached.frames.length == gn && prevFrames == null)
                ? cached.frames : new ActionGroupFrame[gn];
        boolean anyInterp = false;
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
            Optional<RenderPose> prevOpt = Optional.empty();
            if (prevFrames != null && kind.allowsMotionInterpolation()) {
                for (int pi = 0, pn = prevFrames.length; pi < pn; pi++) {
                    ActionGroupFrame pf = prevFrames[pi];
                    if (pf != null && pf.groupId() == childGid) {
                        RenderPose pp = pf.currentPose();
                        if (!pp.equals(pose)) {
                            prevOpt = Optional.of(pp);
                            anyInterp = true;
                        }
                        break;
                    }
                }
            }
            List<ModelPartRef> immutableParts = bucket.size() == 1 ? List.of(bucket.get(0)) : List.copyOf(bucket);
            ActionGroupFrame frame = new ActionGroupFrame(
                    childGid, parentGid, kind, rev, pose, prevOpt, immutableParts, groupParams);
            frames[gi] = frame;
            builder.addGroup(frame);
        }
        cached.childGids = gids;
        cached.frames = frames;
        cached.hasActiveInterp = anyInterp;
    }

    /**
     * Cached single-group rigid moving emitter (e.g. legacy 2-part door lower+upper leaf, 25G DC600V swinging end door):
     * emits ONE {@link ActionGroupFrame} with constant {@code StructureRevision} and 20Hz {@code (prevPose, currPose)}
     * renderer interpolation when moving, settling back to zero-allocation reuse when stationary.
     */
    private void emitRigidMovingGroupCached(
            RenderSubmission.Builder builder,
            long gid,
            long parentGid,
            ActionGroupFrame.GroupKind kind,
            RenderPose pose,
            long stateSig,
            long structSig,
            java.util.function.Supplier<List<ModelPartRef>> partsSupplier,
            InstanceParams groupParams,
            Set<Long> liveChildren) {
        liveChildren.add(gid);
        CachedAnimFrames cached = animFramesCache.get(gid);
        if (cached != null
                && cached.stateSig == stateSig
                && cached.parentGid == parentGid
                && cached.frames.length == 1
                && (cached.anchorPose == pose || cached.anchorPose.equals(pose))) {
            if (cached.hasActiveInterp) {
                ActionGroupFrame old = cached.frames[0];
                if (old.previousMotionPose().isPresent()) {
                    cached.frames[0] = new ActionGroupFrame(
                            old.groupId(), old.parentGroupId(), old.kind(), old.structureRevision(),
                            old.currentPose(), Optional.empty(), old.parts(), old.groupParams());
                }
                cached.hasActiveInterp = false;
            }
            builder.addGroup(cached.frames[0]);
            return;
        }
        RenderPose prevPose = (tickInterpEnabled && cached != null && cached.parentGid == parentGid && cached.frames.length == 1)
                ? cached.frames[0].currentPose() : null;
        long rev = nextRev(gid, structSig);
        List<ModelPartRef> parts = (cached != null && cached.frames.length == 1 && cached.frames[0].structureRevision() == rev)
                ? cached.frames[0].parts()
                : partsSupplier.get();
        if (parts == null || parts.isEmpty()) {
            return;
        }
        Optional<RenderPose> prevOpt = (prevPose != null && kind.allowsMotionInterpolation() && !prevPose.equals(pose))
                ? Optional.of(prevPose) : Optional.empty();
        ActionGroupFrame frame = new ActionGroupFrame(
                gid, parentGid, kind, rev, pose, prevOpt, parts, groupParams);
        if (cached == null) {
            cached = new CachedAnimFrames();
            animFramesCache.put(gid, cached);
        }
        cached.stateSig = stateSig;
        cached.parentGid = parentGid;
        cached.anchorPose = pose;
        cached.hasActiveInterp = prevOpt.isPresent();
        cached.childGids = new long[]{gid};
        cached.frames = new ActionGroupFrame[]{frame};
        builder.addGroup(frame);
    }

    public void tickCarriageAnimations(
            UUID trainId,
            UUID carId,
            RenderPose bodyPose,
            Map<Cell, BlockStateData> cells,
            long nowTick,
            RainProbe rainProbe,
            HandleLookup handleLookup) {
        tickCarriageAnimations(trainId, carId, bodyPose, cells, nowTick, rainProbe, handleLookup, cells);
    }

    private void tickCarriageAnimations(UUID trainId, UUID carId, RenderPose bodyPose,
            Map<Cell, BlockStateData> cells, long nowTick, RainProbe rainProbe, HandleLookup handleLookup,
            Map<Cell, BlockStateData> layoutCells) {
        if (carId == null || cells == null || cells.isEmpty()) return;
        DynamicCellIndex index = indexForCarriage(carId, layoutCells);
        List<DynamicCellEntry> tickables = index.tickableCells();
        if (tickables.isEmpty()) return;
        RenderPose safePose = bodyPose != null ? bodyPose : RenderPose.IDENTITY;
        RainProbe safeRain = rainProbe != null ? rainProbe : RainProbe.NEVER;
        HandleLookup safeHandles = handleLookup != null ? handleLookup : HandleLookup.NEUTRAL;
        Set<Long> tickGroups = tickGroupsByCarriage.computeIfAbsent(carId, k -> new HashSet<>());

        for (int ti = 0, tn = tickables.size(); ti < tn; ti++) {
            DynamicCellEntry dce = tickables.get(ti);
            Cell cell = dce.cell();
            BlockStateData b = cells == layoutCells ? dce.state() : cells.get(cell);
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
                float target = isCovered ? (open ? 1.0f : 0.0f) : (coupled ? 0.0f : (open ? 1.0f : 0.0f));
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

    /** Returns {@code true} if any chaser/wiper/cab-handle animation moved on the latest tick for {@code carId}. */
    public boolean hasActiveAnimationTick(UUID carId) {
        if (carId == null) return false;
        Set<Long> groups = tickGroupsByCarriage.get(carId);
        if (groups == null || groups.isEmpty()) return false;
        for (Long gid : groups) {
            LinearChaser ch = chasers.get(gid);
            if (ch != null && Math.abs(ch.current() - ch.previous()) > 1e-6f) {
                return true;
            }
            WiperAndPartKinematics.Ss7dWiperController sw = ss7dWipers.get(gid);
            if (sw != null && !sw.parked()) {
                return true;
            }
            WiperAndPartKinematics.Cr200jWiperChaser cw = cr200jWipers.get(gid);
            if (cw != null && Math.abs(cw.value(1.0f) - cw.value(0.0f)) > 1e-6f) {
                return true;
            }
            HandleState currH = currCabHandles.get(gid);
            if (currH != null && !currH.equals(prevCabHandles.get(gid))) {
                return true;
            }
        }
        return false;
    }

    /** Returns {@code true} if {@code carId} contains cab consoles or electronic displays that may update while parked. */
    public boolean hasLiveDisplayCandidate(UUID carId, Map<Cell, BlockStateData> cells) {
        if (carId == null || cells == null || cells.isEmpty()) return false;
        return indexForCarriage(carId, cells).hasLiveDisplayCandidate();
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
        emitCarriageDynamics(ctx, builder, pendingTextures, ctx.cells());
    }

    void emitCarriageDynamics(CarriageEmitContext ctx, RenderSubmission.Builder builder,
            Map<String, DynamicTextureSpec> pendingTextures, Map<Cell, BlockStateData> layoutCells) {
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

        DynamicCellIndex cellIndex = indexForCarriage(carId, layoutCells);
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
                    carId, carKey, bodyGid, layoutCells, ctx.attachments(), cellIndex,
                    parsedAtt, carriageFloorOffset, assets, builder);
            rigid.queueTextures(assets, texSink, tickInterpEnabled);
            // Static rigidParts are now merged directly into bodyGid (ONE static renderer group per carriage)!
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
                    carId, carKey, bodyGid, layoutCells, ctx.attachments(), cellIndex,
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
            cellsToEmit = cellIndex.dynamicCells();
        }

        for (int di = 0, dn = cellsToEmit.size(); di < dn; di++) {
            DynamicCellEntry dce = cellsToEmit.get(di);
            if (dce.arm() != null) {
                if (!mergeRigid) continue;
                var arm = dce.arm();
                long gid = ActionGroupId.forCoupler(carId, dce.cellKey());
                var partner = resolveCoupledPartnerCached(gid, carId, bodyPose, dce.cell(), dce.state().blockId().path(),
                        dce.facing(), ctx.composition(), ctx.interpolatedAllPoses(), ctx.partnerCellsLookup());
                couplerCoupledState.put(gid, partner != null);
                Vec pivot = rotatedBlockPoint(dce.cell(), dce.facing(), arm.pivot());
                double yaw = facingYawRadians(dce.facing());
                if (partner != null) {
                    Vec direction = partner.partnerContactInMyBody().subtract(pivot);
                    if (Math.hypot(direction.x(), direction.z()) > 1e-6) yaw = Math.atan2(-direction.x(), -direction.z());
                }
                var pose = RenderPose.rigid(pivot, Quat.rotationY(smoothCouplerYaw(gid, yaw, partner != null)));
                emitPoseAnimatedPartsCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.COUPLER, pose,
                        System.identityHashCode(arm), arm::parts, InstanceParams.DEFAULT, liveChildren);
                continue;
            }
            Cell cell = dce.cell();
            BlockStateData b = ctx.cells() == layoutCells ? dce.state() : ctx.cells().get(cell);
            Map<String, String> props = b.properties();
            String cKey = dce.cellKey();

            // 0. Standalone Bogey Top Bolster & Separate EMU Floor (carriageView = true, follows BogeyCellData!)
            if (isStandaloneBogeyBlock(b)) {
                emitStandaloneBogeyTop(carId, bodyGid, cell, cKey, b, props, liveChildren, builder);
                continue;
            }

            String path = b.blockId().path();
            Face facing = dce.facing();

            if (isBlockStateDoor(path)) {
                long gid = ActionGroupId.forMovingPart(carId, "door:" + cKey);
                long signature = 31L * b.blockId().hashCode() + props.hashCode();
                emitRigidMovingGroupCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()), signature, signature,
                        () -> List.of(ModelPartRef.of(CarriageRenderEmitter.blockStateGeometryId(b), "solid")),
                        InstanceParams.DEFAULT, liveChildren);
                continue;
            }

            // 1. Custom Rendered Doors & CRH1/CRH2 Doors
            //    Static door frames live in rigid_attach on running carriages (or dedicated STATIC_WORLD group in world);
            //    ONLY moving door leaves emit as DOOR_OR_MOVING_PART with constant StructureRevision!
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
                if (!mergeRigid) {
                    List<ModelPartRef> frameParts = emitDoorFrameParts(path, facing, leftSide, hasFrame);
                    if (!frameParts.isEmpty()) {
                        long frameGid = ActionGroupId.forMovingPart(carId, "door_frame:" + cKey);
                        liveChildren.add(frameGid);
                        long fRev = nextRev(frameGid, Objects.hash(path, facing.ordinal(), leftSide, hasFrame));
                        builder.addGroup(new ActionGroupFrame(
                                frameGid, bodyGid,
                                bodyGid == ActionGroupFrame.ROOT_PARENT
                                        ? ActionGroupFrame.GroupKind.STATIC_WORLD
                                        : ActionGroupFrame.GroupKind.ATTACHMENT,
                                fRev, RenderPose.translated(cell.x(), cell.y(), cell.z()),
                                Optional.empty(), frameParts, InstanceParams.DEFAULT));
                    }
                }
                LegacyDoorSpec legacySpec = LEGACY_CUSTOM_DOORS.get(path);
                if (legacySpec != null) {
                    // Legacy 2-part door: lower + upper move rigidly together -> ONE moving subgroup (upper at +1Y)!
                    RenderPose leafPose = RenderPose.translated(cell.x(), cell.y(), cell.z())
                            .compose(DoorRenderEmitter.legacyTwoPartDoorPose(facing, leftSide, legacySpec.slideDoor(), prog));
                    long doorSig = (((long) System.identityHashCode(b)) << 32)
                            ^ (Float.floatToIntBits(prog) & 0xFFFFFFFFL)
                            ^ ((leftSide ? 1L : 0L) << 1);
                    long structSig = Objects.hash("legacy_door", path, leftSide);
                    emitRigidMovingGroupCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                            leafPose, doorSig, structSig, () -> {
                                String lower = leftSide ? legacySpec.leftBottom() : legacySpec.rightBottom();
                                String upper = leftSide ? legacySpec.leftTop() : legacySpec.rightTop();
                                List<ModelPartRef> leafParts = new ArrayList<>(2);
                                if (lower != null && !lower.isBlank()) {
                                    leafParts.add(ModelPartRef.of(lower, "cutout", RenderPose.IDENTITY));
                                }
                                if (upper != null && !upper.isBlank()) {
                                    leafParts.add(ModelPartRef.of(upper, "cutout", RenderPose.translated(0.0, 1.0, 0.0)));
                                }
                                return List.copyOf(leafParts);
                            }, InstanceParams.DEFAULT, liveChildren);
                } else {
                    long doorSig = (((long) System.identityHashCode(b)) << 32)
                            ^ (Float.floatToIntBits(prog) & 0xFFFFFFFFL)
                            ^ ((leftSide ? 1L : 0L) << 1) ^ ((revSlide ? 1L : 0L) << 3);
                    emitPoseAnimatedPartsCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                            RenderPose.translated(cell.x(), cell.y(), cell.z()),
                            doorSig, () -> emitDoorLeafParts(path, facing, leftSide, revSlide, prog),
                            InstanceParams.DEFAULT, liveChildren);
                }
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
                float targetProg = isCovered ? (open ? 1.0f : 0.0f) : (cp != null ? 0.0f : (open ? 1.0f : 0.0f));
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
                // Both mounts must follow the same presented bodies as the visible end faces.
                long armGid = ActionGroupId.forCoupler(carId, "ef_arm:" + cKey);
                CoupledPartner cp = bodyGid == ActionGroupFrame.ROOT_PARENT ? null : resolveCoupledPartnerCached(
                        armGid, carId, bodyPose, cell, path, facing, ctx.composition(), ctx.interpolatedAllPoses(), ctx.partnerCellsLookup());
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
                        liveChildren, this::nextRev, false);
                if (EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)) {
                    RenderPose doorPose = EndFaceDeformEmitter.carriage25DoorPose(cell, facing, doorProg);
                    long dSig = (Float.floatToIntBits(doorProg) * 31L) ^ facing.ordinal();
                    emitRigidMovingGroupCached(builder, doorChaserId, bodyGid,
                            ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                            doorPose, dSig, Objects.hash("ef25g_door", facing.ordinal()),
                            () -> List.of(ModelPartRef.of(CouplerRenderEmitter.CARRIAGE25_END_DOOR, "cutout")),
                            InstanceParams.DEFAULT, liveChildren);
                }

                Optional<CouplerCellData> couplerData = b.payloadAs(CouplerCellData.class);
                if (bodyGid != ActionGroupFrame.ROOT_PARENT) {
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
                if (bodyGid == ActionGroupFrame.ROOT_PARENT) {
                    // Static world CRH1A head: coupler_rear never moves -> STATIC_WORLD; ONLY telescoping coupler_front moves!
                    RenderPose worldArmAnchor = RenderPose.rigid(pivot, Quat.rotationY(facingYawRadians(facing)));
                    long rearGid = ActionGroupId.forMovingPart(carId, "crh1rear:" + cKey);
                    liveChildren.add(rearGid);
                    long rRev = nextRev(rearGid, Objects.hash("crh1rear", facing.ordinal()));
                    RenderPose rearPose = worldArmAnchor.compose(
                            RenderPose.fromMat4(CouplerCoverKinematics.armAtAxis(InterCarriageVisualEmitter.CRH1A_ARM_ORIGIN)));
                    builder.addGroup(new ActionGroupFrame(
                            rearGid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD, rRev,
                            rearPose, Optional.empty(),
                            List.of(ModelPartRef.of(CouplerRenderEmitter.CRH1_HEAD_COUPLER_REAR, "cutout")),
                            InstanceParams.DEFAULT));
                    long frontSig = (Float.floatToIntBits(prog) * 31L) ^ facing.ordinal();
                    emitPoseAnimatedPartsCached(builder, armGid, ActionGroupFrame.ROOT_PARENT,
                            ActionGroupFrame.GroupKind.COUPLER, worldArmAnchor, frontSig,
                            () -> List.of(new ModelPartRef(
                                    CouplerRenderEmitter.CRH1_HEAD_COUPLER_FRONT, "cutout",
                                    RenderPose.fromMat4(CouplerCoverKinematics.crh1CouplerFrontTransform(
                                            InterCarriageVisualEmitter.CRH1A_ARM_ORIGIN, true, prog)),
                                    InstanceParams.DEFAULT)),
                            InstanceParams.DEFAULT, liveChildren);
                } else {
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
                }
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
                boolean paintComplete = true;
                for (int hi = 0, hn = hashes.size(); hi < hn; hi++) {
                    String h = hashes.get(hi);
                    queueTexture("paint:" + h, h, assets, texSink);
                    if (assets.hasTexture(h)) readyMask = readyMask * 31L + (hi + 1L);
                    else paintComplete = false;
                }
                long cfgSig = cfg.renderSignature();
                String geomId = "hexie:fpp_cfg:" + Long.toHexString(cfgSig) + "_" + facing.ordinal() + "_" + Long.toHexString(readyMask) + (paintComplete ? "" : "~pending");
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
                boolean paintComplete = true;
                for (int hi = 0, hn = hashes.size(); hi < hn; hi++) {
                    String h = hashes.get(hi);
                    queueTexture("paint:" + h, h, assets, texSink);
                    if (assets.hasTexture(h)) readyMask = readyMask * 31L + (hi + 1L);
                    else paintComplete = false;
                }
                long cfgSig = CustomSceneEmitter.roofSignature(cfg);
                String geomId = "hexie:fpr_cfg:" + Long.toHexString(cfgSig) + "_" + facing.ordinal()
                        + "_" + (acOpen ? 1 : 0) + "_" + Long.toHexString(readyMask) + (paintComplete ? "" : "~pending");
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
                boolean paintComplete = true;
                for (int hi = 0, hn = hashes.size(); hi < hn; hi++) {
                    String h = hashes.get(hi);
                    queueTexture("paint:" + h, h, assets, texSink);
                    if (assets.hasTexture(h)) readyMask = readyMask * 31L + (hi + 1L);
                    else paintComplete = false;
                }
                long cfgSig = CustomSceneEmitter.omniSignature(cfg);
                String geomId = "hexie:fpo_cfg:" + Long.toHexString(cfgSig) + "_" + facing.ordinal() + "_" + Long.toHexString(readyMask) + (paintComplete ? "" : "~pending");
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

            // 8. ModelWorkbench (D3-05 + original CreateContraptionGroups/ModelWorkbenchGroups split:
            //    STATIC roots live in rigid_attach on running carriages or a fixed STATIC_WORLD group in world;
            //    each top-level DOOR root compiles its bind-pose mesh ONCE and animates purely by Pose!)
            if ("model_workbench".equals(path)) {
                long chaserGid = ActionGroupId.forMovingPart(carId, "wb:" + cKey);
                long curAssetGen = assets.assetGeneration();
                boolean isCarriage = mergeRigid;
                boolean isLeading = !isCarriage || isWorkbenchCellLeading(
                        cell, parseFace(props.get("facing")), travelSign, bodyPose.rotation(), ctx.worldVelocity());
                CachedStaticAttachment cached = staticAttachmentCache.get(chaserGid);
                WorkbenchModels.SceneConfig cfg;
                boolean hasDoor;
                boolean hasCoupler;
                boolean hasDirLamp;
                List<String> allTexHashes;
                if (cached != null && cached.srcState == b && cached.wbCfg != null
                        && (cached.assetGen == curAssetGen || cached.wbAssets.complete)) {
                    cfg = cached.wbCfg;
                    hasDoor = cached.hasDoorNode;
                    hasCoupler = isCarriage && cached.hasCouplerNode;
                    hasDirLamp = isCarriage && cached.hasDirLamp;
                    allTexHashes = cached.texHashes;
                    if (!hasDoor && !hasCoupler && cached.bodyGid == bodyGid && cached.frame != null
                            && (!hasDirLamp || cached.lastLeading == isLeading)) {
                        liveChildren.add(chaserGid);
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
                    boolean cfgHasCoupler = hasTopLevelCouplerRoot(cfg);
                    boolean cfgHasDirLamp = CustomSceneEmitter.hasAnyDirectionalLampNode(cfg);
                    hasCoupler = isCarriage && cfgHasCoupler;
                    hasDirLamp = isCarriage && cfgHasDirLamp;
                    WorkbenchAssets resolved = new WorkbenchAssets(cfg, assets, false);
                    allTexHashes = resolved.textureHashes;
                    CachedStaticAttachment entry = cached != null ? cached : new CachedStaticAttachment();
                    entry.srcState = b;
                    entry.bodyGid = bodyGid;
                    entry.assetGen = curAssetGen;
                    entry.wbCfg = cfg;
                    entry.wbAssets = resolved;
                    entry.hasDoorNode = hasDoor;
                    entry.hasCouplerNode = cfgHasCoupler;
                    entry.hasDirLamp = cfgHasDirLamp;
                    entry.texHashes = allTexHashes;
                    entry.frame = null;
                    staticAttachmentCache.put(chaserGid, entry);
                    cached = entry;
                }
                for (int hi = 0, hn = allTexHashes.size(); hi < hn; hi++) {
                    String h = allTexHashes.get(hi);
                    queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(h, false), h, assets, texSink);
                    queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(h, true), h, assets, texSink);
                }
                WorkbenchAssets wb = cached.wbAssets;
                long readyMask = wb.readyMask;
                int leadBit = hasDirLamp ? (isLeading ? 1 : 2) : 0;
                if (!hasDoor && !hasCoupler) {
                    liveChildren.add(chaserGid);
                    long cfgSig = cfg.renderSignature();
                    String geomId = "hexie:wb_cfg:" + Long.toHexString(cfgSig) + "_" + Long.toHexString(readyMask) + (wb.complete ? "" : "~pending");
                    WorkbenchSplitMeta meta = resolveWorkbenchSplitMeta(builder, geomId, assets,
                            () -> CustomSceneEmitter.buildWorkbenchSplitMeshes(
                                    geomId, 1L, cfg, 0.0f, wb::meshForHash, wb::hasTexture));
                    List<ModelPartRef> parts = buildWorkbenchPartRefs(geomId, meta, RenderPose.IDENTITY, isCarriage, isLeading);
                    long rev = nextRev(chaserGid, (cfgSig * 31L + readyMask) * 7L + leadBit);
                    ActionGroupFrame.GroupKind wbKind = bodyGid == ActionGroupFrame.ROOT_PARENT
                            ? ActionGroupFrame.GroupKind.STATIC_WORLD : ActionGroupFrame.GroupKind.ATTACHMENT;
                    ActionGroupFrame frame = new ActionGroupFrame(
                            chaserGid, bodyGid, wbKind, rev,
                            RenderPose.translated(cell.x(), cell.y(), cell.z()),
                            Optional.empty(),
                            parts,
                            InstanceParams.DEFAULT);
                    cached.bodyGid = bodyGid;
                    cached.lastLeading = isLeading;
                    cached.frame = frame;
                    builder.addGroup(frame);
                    continue;
                }

                boolean open = props.containsKey("open")
                        ? "true".equalsIgnoreCase(props.get("open"))
                        : b.payloadAs(ModelWorkbenchCellData.class).map(ModelWorkbenchCellData::doorOpen).orElse(false);
                float doorProg = hasDoor ? sampleChaser(chaserGid, open ? 1.0f : 0.0f, partialTick) : 0.0f;

                if (!hasNestedDoorNode(cfg) && (hasTopLevelDoorRoot(cfg) || hasCoupler)) {
                    boolean includeCouplersInStatic = !isCarriage;
                    // 1) Static roots: on running carriages without directional lamps they are ALREADY merged into rigid_attach!
                    if ((!mergeRigid || hasDirLamp) && hasVisibleStaticRoots(cfg, includeCouplersInStatic)) {
                        long staticGid = ActionGroupId.forMovingPart(carId, "wb_static:" + cKey);
                        liveChildren.add(staticGid);
                        long sSig = workbenchStaticSignature(cfg, includeCouplersInStatic);
                        long staticStateSig = (sSig * 31L + readyMask) * 7L + leadBit;
                        CachedAnimFrames sc = animFramesCache.get(staticGid);
                        if (sc != null && sc.stateSig == staticStateSig && sc.parentGid == bodyGid && sc.frames.length == 1) {
                            builder.addGroup(sc.frames[0]);
                        } else {
                            String staticGeomId = "hexie:wb_st:" + Long.toHexString(sSig) + "_" + Long.toHexString(readyMask)
                                    + (includeCouplersInStatic ? "_c" : "") + (wb.complete ? "" : "~pending");
                            WorkbenchSplitMeta meta = resolveWorkbenchSplitMeta(builder, staticGeomId, assets,
                                    () -> CustomSceneEmitter.buildWorkbenchStaticSplitMeshes(
                                            staticGeomId, 1L, cfg, true, false, includeCouplersInStatic,
                                            0.5, 0.0, 0.5, wb::meshForHash, wb::hasTexture));
                            List<ModelPartRef> parts = buildWorkbenchPartRefs(
                                    staticGeomId, meta, RenderPose.IDENTITY, isCarriage, isLeading);
                            long sRev = nextRev(staticGid, staticStateSig);
                            RenderPose anchor = RenderPose.translated(cell.x(), cell.y(), cell.z());
                            ActionGroupFrame frame = new ActionGroupFrame(
                                    staticGid, bodyGid,
                                    bodyGid == ActionGroupFrame.ROOT_PARENT
                                            ? ActionGroupFrame.GroupKind.STATIC_WORLD
                                            : ActionGroupFrame.GroupKind.ATTACHMENT,
                                    sRev, anchor,
                                    Optional.empty(),
                                    parts,
                                    InstanceParams.DEFAULT);
                            if (sc == null) {
                                sc = new CachedAnimFrames();
                                animFramesCache.put(staticGid, sc);
                            }
                            sc.stateSig = staticStateSig;
                            sc.parentGid = bodyGid;
                            sc.anchorPose = anchor;
                            sc.childGids = new long[]{staticGid};
                            sc.frames = new ActionGroupFrame[]{frame};
                            builder.addGroup(frame);
                        }
                    }
                    // 2) Top-level DOOR roots: bind-pose mesh compiled ONCE + animated purely via GroupPose!
                    double baseX = cell.x() + 0.5;
                    double baseY = cell.y();
                    double baseZ = cell.z() + 0.5;
                    int progBits = Float.floatToIntBits(doorProg);
                    List<WorkbenchModels.Node> roots = cfg.roots();
                    for (int ri = 0, rn = roots.size(); ri < rn; ri++) {
                        WorkbenchModels.Node root = roots.get(ri);
                        if (root == null || !root.visible()) continue;
                        if (root.nodeType() == WorkbenchModels.NodeType.DOOR) {
                            long doorGid = ActionGroupId.forMovingPart(carId, "wb_door:" + cKey + ":" + root.id());
                            liveChildren.add(doorGid);
                            long rSig = root.renderSignature();
                            long doorStateSig = ((rSig * 31L + readyMask) * 31L + progBits) * 7L + leadBit;
                            CachedAnimFrames dc = animFramesCache.get(doorGid);
                            if (dc != null && dc.stateSig == doorStateSig && dc.parentGid == bodyGid && dc.frames.length == 1) {
                                if (dc.hasActiveInterp) {
                                    ActionGroupFrame old = dc.frames[0];
                                    if (old.previousMotionPose().isPresent()) {
                                        dc.frames[0] = new ActionGroupFrame(
                                                old.groupId(), old.parentGroupId(), old.kind(), old.structureRevision(),
                                                old.currentPose(), Optional.empty(), old.parts(), old.groupParams());
                                    }
                                    dc.hasActiveInterp = false;
                                }
                                builder.addGroup(dc.frames[0]);
                                continue;
                            }
                            RenderPose prevDoorPose = (tickInterpEnabled && dc != null && dc.parentGid == bodyGid && dc.frames.length == 1)
                                    ? dc.frames[0].currentPose() : null;
                            String doorGeomId = "hexie:wb_dr:" + Long.toHexString(rSig) + "_" + Long.toHexString(readyMask) + (wb.complete ? "" : "~pending");
                            WorkbenchSplitMeta meta = resolveWorkbenchSplitMeta(builder, doorGeomId, assets,
                                    () -> CustomSceneEmitter.buildWorkbenchRootSplitMeshes(
                                            doorGeomId, 1L, root, 0.0, 0.0, 0.0,
                                            wb::meshForHash, wb::hasTexture));
                            List<ModelPartRef> parts = buildWorkbenchPartRefs(
                                    doorGeomId, meta, RenderPose.IDENTITY, isCarriage, isLeading);
                            long doorRev = nextRev(doorGid, (rSig * 31L + readyMask) * 7L + leadBit);
                            RenderPose doorPose = CustomSceneEmitter.emitWorkbenchDoorPose(baseX, baseY, baseZ, root, doorProg);
                            Optional<RenderPose> prevDoorOpt = (prevDoorPose != null && !prevDoorPose.equals(doorPose))
                                    ? Optional.of(prevDoorPose) : Optional.empty();
                            ActionGroupFrame frame = new ActionGroupFrame(
                                    doorGid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                                    doorRev, doorPose, prevDoorOpt,
                                    parts,
                                    InstanceParams.DEFAULT);
                            if (dc == null) {
                                dc = new CachedAnimFrames();
                                animFramesCache.put(doorGid, dc);
                            }
                            dc.stateSig = doorStateSig;
                            dc.parentGid = bodyGid;
                            dc.anchorPose = doorPose;
                            dc.hasActiveInterp = prevDoorOpt.isPresent();
                            dc.childGids = new long[]{doorGid};
                            dc.frames = new ActionGroupFrame[]{frame};
                            builder.addGroup(frame);
                        } else if (hasCoupler && root.nodeType() == WorkbenchModels.NodeType.COUPLER) {
                            // 3) Top-level COUPLER roots on running carriages: pivoted at CouplerSpec.pivot & swung smoothly toward coupled partner!
                            WorkbenchModels.CouplerSpec cs = root.couplerSpec() != null
                                    ? root.couplerSpec() : WorkbenchModels.CouplerSpec.DEFAULT;
                            long couplerGid = ActionGroupId.forMovingPart(carId, "wb_cpl:" + cKey + ":" + root.id());
                            Vec pivot = new Vec(baseX + cs.pivotX(), baseY + cs.pivotY(), baseZ + cs.pivotZ());
                            Vec contact = new Vec(baseX + cs.contactX(), baseY + cs.contactY(), baseZ + cs.contactZ());
                            double armLen = Math.max(0.05, Math.hypot(contact.x() - pivot.x(), contact.z() - pivot.z()));
                            Face effFacing = cs.effectiveFacing();
                            WorkbenchCouplerArm myArm = new WorkbenchCouplerArm(root.id(), effFacing, pivot, contact, armLen);
                            CoupledPartner cp = resolveWorkbenchCouplerPartnerCached(
                                    couplerGid, carId, bodyPose, cell, myArm,
                                    ctx.composition(), ctx.interpolatedAllPoses(), ctx.partnerCellsLookup());
                            double restDx = cs.contactX() - cs.pivotX();
                            double restDz = cs.contactZ() - cs.pivotZ();
                            double restYaw = Math.hypot(restDx, restDz) > 1e-4
                                    ? Math.atan2(-restDx, -restDz)
                                    : facingYawRadians(effFacing);
                            double desiredYaw = restYaw;
                            if (cp != null) {
                                Vec dir = cp.partnerContactInMyBody().subtract(pivot);
                                if (Math.hypot(dir.x(), dir.z()) > 1e-6) {
                                    desiredYaw = Math.atan2(-dir.x(), -dir.z());
                                }
                            }
                            double smoothYaw = smoothCouplerYaw(couplerGid, desiredYaw, cp != null);
                            double deltaYaw = Math.atan2(Math.sin(smoothYaw - restYaw), Math.cos(smoothYaw - restYaw));
                            long rSig = root.renderSignature();
                            String couplerGeomId = "hexie:wb_cp:" + Long.toHexString(rSig) + "_" + Long.toHexString(readyMask) + (wb.complete ? "" : "~pending");
                            WorkbenchSplitMeta meta = resolveWorkbenchSplitMeta(builder, couplerGeomId, assets,
                                    () -> CustomSceneEmitter.buildWorkbenchRootSplitMeshes(
                                            couplerGeomId, 1L, root,
                                            -cs.pivotX(), -cs.pivotY(), -cs.pivotZ(),
                                            wb::meshForHash, wb::hasTexture));
                            List<ModelPartRef> parts = buildWorkbenchPartRefs(
                                    couplerGeomId, meta, RenderPose.IDENTITY, isCarriage, isLeading);
                            long structSig = (rSig * 31L + readyMask) * 7L + leadBit;
                            RenderPose couplerPose = RenderPose.rigid(pivot, Quat.rotationY(deltaYaw));
                            emitRigidMovingGroupCached(builder, couplerGid, bodyGid, ActionGroupFrame.GroupKind.COUPLER,
                                    couplerPose, structSig, structSig, () -> parts, InstanceParams.DEFAULT, liveChildren);
                        }
                    }
                    continue;
                }

                // Fallback ONLY for legacy nested DOOR nodes inside a non-DOOR parent group
                liveChildren.add(chaserGid);
                long cfgSig = cfg.renderSignature();
                long meshSig = (cfgSig * 31L + Float.floatToIntBits(doorProg) * 17L + readyMask) * 7L + leadBit;
                long rev = nextRev(chaserGid, meshSig);
                String geomId = "hexie:car_wb:" + carKey + ":" + cellUnderscoreKey(cell);
                CustomSceneEmitter.WorkbenchSplitMeshes split = CustomSceneEmitter.buildWorkbenchSplitMeshes(
                        geomId, rev, cfg, doorProg, wb::meshForHash, wb::hasTexture);
                List<ModelPartRef> fallbackParts = new ArrayList<>(1 + split.lampBuckets().size());
                if (!split.normalMesh().isEmpty()) {
                    if (needsMesh(chaserGid, meshSig)) {
                        builder.addProceduralMesh(split.normalMesh());
                    }
                    fallbackParts.add(ModelPartRef.of(geomId, "solid"));
                }
                for (CustomSceneEmitter.WorkbenchLampBucket lb : split.lampBuckets()) {
                    if (lb.mesh().isEmpty()) continue;
                    builder.addProceduralMesh(lb.mesh());
                    boolean lit = !isCarriage
                            || lb.mode() == WorkbenchModels.LampMode.ALWAYS
                            || (lb.mode() == WorkbenchModels.LampMode.HEADLIGHT ? isLeading : !isLeading);
                    fallbackParts.add(new ModelPartRef(
                            lb.mesh().geometryId(), "solid", RenderPose.IDENTITY,
                            lit ? lb.litParams() : InstanceParams.DEFAULT));
                }
                builder.addGroup(new ActionGroupFrame(
                        chaserGid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART, rev,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        Optional.empty(),
                        fallbackParts,
                        InstanceParams.DEFAULT));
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
                if (!mergeRigid && sidePlates) {
                    long plateGid = ActionGroupId.forMovingPart(carId, "ss7d_plates:" + cKey);
                    liveChildren.add(plateGid);
                    long pRev = nextRev(plateGid, Objects.hash("ss7d_plates", facing.ordinal()));
                    RenderPose sidePose = SignageSurfaceEmitter.blockFacingPose(new Cell(0, 0, 0), facing);
                    builder.addGroup(new ActionGroupFrame(
                            plateGid, bodyGid,
                            bodyGid == ActionGroupFrame.ROOT_PARENT
                                    ? ActionGroupFrame.GroupKind.STATIC_WORLD
                                    : ActionGroupFrame.GroupKind.ATTACHMENT,
                            pRev, RenderPose.translated(cell.x(), cell.y(), cell.z()),
                            Optional.empty(),
                            List.of(new ModelPartRef(
                                    CouplerRenderEmitter.SS7D_HEAD_SIDE_PLATES, "cutout", sidePose, InstanceParams.DEFAULT)),
                            InstanceParams.DEFAULT));
                }
                long wiperSig = (Float.floatToIntBits(leftDeg) * 31L)
                        ^ (Float.floatToIntBits(rightDeg) * 17L) ^ facing.ordinal();
                emitPoseAnimatedPartsCached(builder, wiperGid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                        RenderPose.translated(cell.x(), cell.y(), cell.z()),
                        wiperSig, () -> WiperAndPartKinematics.emitSs7dWiperParts(facing, leftDeg, rightDeg),
                        InstanceParams.DEFAULT, liveChildren);

                long hookGid = ActionGroupId.forCoupler(carId, "ss7d_hook:" + cKey);
                CoupledPartner cp = bodyGid == ActionGroupFrame.ROOT_PARENT ? null : resolveCoupledPartnerCached(
                        hookGid, carId, bodyPose, cell, path, facing, ctx.composition(), ctx.interpolatedAllPoses(), ctx.partnerCellsLookup());
                couplerCoupledState.put(hookGid, cp != null);
                boolean openKnuckle = !"false".equalsIgnoreCase(props.get("open")) && cp == null;
                float knuckleProg = sampleChaser(hookGid, openKnuckle ? 1.0f : 0.0f, partialTick);
                Vec pivot = rotatedBlockPoint(cell, facing, CouplerRenderEmitter.SS7D_HEAD_ARM_ORIGIN)
                        .add(new Vec(0.0, bodyGid != ActionGroupFrame.ROOT_PARENT ? -carriageFloorOffset : 0.0, 0.0));
                if (bodyGid == ActionGroupFrame.ROOT_PARENT) {
                    // Static world SS7D head: hook body never pivots -> STATIC_WORLD; ONLY knuckle rotates!
                    RenderPose worldHookAnchor = RenderPose.rigid(pivot, Quat.rotationY(facingYawRadians(facing)));
                    long staticHookGid = ActionGroupId.forMovingPart(carId, "ss7d_hook_static:" + cKey);
                    liveChildren.add(staticHookGid);
                    long hRev = nextRev(staticHookGid, Objects.hash("ss7d_hook_static", facing.ordinal()));
                    ModelPartRef hookPart = CouplerRenderEmitter.emitSs7dHeadHookOnly(Face.NORTH, true);
                    builder.addGroup(new ActionGroupFrame(
                            staticHookGid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD, hRev,
                            worldHookAnchor.compose(hookPart.localPose()), Optional.empty(),
                            List.of(ModelPartRef.of(hookPart.geometryId(), hookPart.materialId())),
                            InstanceParams.DEFAULT));
                    long hookSig = (Float.floatToIntBits(knuckleProg) * 31L) ^ facing.ordinal();
                    emitPoseAnimatedPartsCached(builder, hookGid, ActionGroupFrame.ROOT_PARENT,
                            ActionGroupFrame.GroupKind.COUPLER, worldHookAnchor, hookSig,
                            () -> CouplerRenderEmitter.emitSs7dHeadKnuckleOnly(Face.NORTH, knuckleProg, true),
                            InstanceParams.DEFAULT, liveChildren);
                } else {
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
                }

                if (!useCachedStaticSignage) {
                    String sid = "chead_" + carKey + "_" + cellUnderscoreKey(cell);
                    long pRev = nextSurfaceRev(sid, Objects.hash(ss7d, facing.ordinal()), liveSurfaces);
                    HeadPlateSurfaceEmitter.emitSs7dNumberPlates(builder, sid, bodyGid, pRev, cell, facing, ss7d);
                }
                continue;
            }

            // 9b. 3D Driving Console Handles + 28m-Culled CTCS2-200H LCD
            //     Static sub-parts (buttons and DMI housings) are merged into bodyGid (carriage) or
            //     STATIC_WORLD (world); ONLY genuinely moving handles/levers live in cab:<cell> (DOOR_OR_MOVING_PART)!
            if (path.endsWith("_driving_console")) {
                ConsoleKind kind = ConsoleKind.fromBlockPath(path);
                if (kind == ConsoleKind.CRH2A_STANDARD) continue;
                if (!mergeRigid) {
                    List<ModelPartRef> staticParts = DrivingConsoleVisualEmitter.emitConsoleStaticParts(kind, facing);
                    if (!staticParts.isEmpty()) {
                        long staticGid = ActionGroupId.forMovingPart(carId, "cab_static:" + cKey);
                        liveChildren.add(staticGid);
                        long sRev = nextRev(staticGid, Objects.hash("cab_static", kind.ordinal(), facing.ordinal()));
                        builder.addGroup(new ActionGroupFrame(
                                staticGid, bodyGid,
                                bodyGid == ActionGroupFrame.ROOT_PARENT
                                        ? ActionGroupFrame.GroupKind.STATIC_WORLD
                                        : ActionGroupFrame.GroupKind.ATTACHMENT,
                                sRev, RenderPose.translated(cell.x(), cell.y(), cell.z()),
                                Optional.empty(), staticParts, InstanceParams.DEFAULT));
                    }
                }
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
                        consoleSig, () -> DrivingConsoleVisualEmitter.emitConsoleMovingParts(kind, facing, hs),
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
                    boolean automatic = currHs.automatic() && !handleLookup.simple(carId, cell, b);
                    if (bodyGid == ActionGroupFrame.ROOT_PARENT) {
                        display = DrivingConsoleVisualEmitter.staticBenchDisplayState(
                                automatic, currHs.power(), currHs.brake());
                    } else {
                        display = dmiOpt.map(CabDmiClientState.Entry::displayState)
                                .orElseGet(() -> CabDisplayState.speedOnly(liveSpeedKmh))
                                .forDesk(liveSpeedKmh, automatic);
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
                if (assets.hasDecalTexture(att.carDecals.get(i).decal().imageHash())) {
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
                if (assets.hasDecalTexture(se.decal().imageHash())) {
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

    private static long paintPartSignature(long sig, PaintModelCache.Model model, Cell cell) {
        // Mix each coordinate separately. Cell.hashCode() aliases common offsets such as (0,1,0) and (0,0,31).
        sig = (sig ^ model.signature()) * 0x100000001b3L;
        sig = (sig ^ model.geometryId().hashCode()) * 0x100000001b3L;
        sig = (sig ^ cell.x()) * 0x100000001b3L;
        sig = (sig ^ cell.y()) * 0x100000001b3L;
        return (sig ^ cell.z()) * 0x100000001b3L;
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
        PaintModelCache.Batch paintBatch = null;
        for (int di = 0, dn = dynamicCells.size(); di < dn; di++) {
            DynamicCellEntry dce = dynamicCells.get(di);
            if (dce.arm() != null) {
                nonRigid.add(dce);
                continue;
            }
            Cell cell = dce.cell();
            BlockStateData b = dce.state();
            Map<String, String> props = b.properties();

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

            if (isFreePlaceBlock(b)) {
                FreePlaceConfig cfg = resolveFreePlaceConfig(b, path);
                FreePlaceModel model = FreePlaceModel.fromId(cfg.modelId());
                RenderPose fpPose = CustomSceneEmitter.computeFreePlacePose(cell, cfg);
                rigidParts.add(ModelPartRef.of("block:" + model.blockId(), "atlas:blocks", fpPose));
                rigidSig = rigidSig * 31L + Objects.hash(cell, cfg.modelId(), cfg.yaw(), cfg.pitch(), cfg.roll(),
                        cfg.offsetX(), cfg.offsetY(), cfg.offsetZ());
                continue;
            }

            PaintModelCache.Key paintKey = switch (path) {
                case "free_paint_panel" -> new PaintModelCache.Key(facing,
                        b.payloadAs(FreePaintPanelCellData.class).map(PanelConfig::fromCellData)
                                .orElse(PanelConfig.DEFAULT), null, false, null);
                case "free_paint_roof" -> new PaintModelCache.Key(facing, null,
                        b.payloadAs(FreePaintRoofCellData.class).map(RoofConfig::fromCellData)
                                .orElse(RoofConfig.DEFAULT), Boolean.parseBoolean(props.get("open")), null);
                case "free_paint_omni" -> new PaintModelCache.Key(facing, null, null, false,
                        b.payloadAs(FreePaintOmniCellData.class).map(OmniConfig::fromCellData)
                                .orElse(OmniConfig.DEFAULT));
                default -> null;
            };
            if (paintKey != null) {
                needBaseDef = true;
                needRoofDef |= paintKey.roof() != null;
                needOmniDef |= paintKey.omni() != null;
                if (paintBatch == null) {
                    // Use one availability snapshot for the descriptor, the mesh and texture requests.
                    Map<String, Boolean> ready = new java.util.LinkedHashMap<>();
                    paintHashSet = ready.keySet();
                    paintBatch = paintModels.new Batch(
                            hash -> ready.computeIfAbsent(hash, assets::hasTexture),
                            id -> !emittedSharedProceduralGeomIds.add(id) || assets.hasCompiledGeometry(id, 1L),
                            builder::addProceduralMesh);
                }
                // Positions belong to the carriage revision. Keep the shared vertices in block space.
                PaintModelCache.Model model = paintBatch.resolve(paintKey);
                ModelPartRef part = model.place(cell.x(), cell.y(), cell.z());
                if (stickeredCells.contains(cell)) {
                    if (stickeredFpParts == null) stickeredFpParts = new ArrayList<>(8);
                    if (stickeredFpCellSet == null) stickeredFpCellSet = new HashSet<>(8);
                    stickeredFpParts.add(part);
                    stickeredFpCellSet.add(cell);
                    stickeredFpSig = paintPartSignature(stickeredFpSig, model, cell);
                } else {
                    rigidParts.add(part);
                    rigidSig = paintPartSignature(rigidSig, model, cell);
                }
                continue;
            }

            if ("model_workbench".equals(path)) {
                Optional<ModelWorkbenchCellData> wbOpt = b.payloadAs(ModelWorkbenchCellData.class);
                WorkbenchModels.SceneConfig cfg = wbOpt.map(WorkbenchModels::fromCellData)
                        .orElse(WorkbenchModels.SceneConfig.EMPTY);
                boolean anyDoor = hasAnyDoorNode(cfg);
                boolean anyCoupler = hasTopLevelCouplerRoot(cfg);
                boolean hasDirLamp = CustomSceneEmitter.hasAnyDirectionalLampNode(cfg);
                boolean nestedDoor = anyDoor && hasNestedDoorNode(cfg);
                if (!anyDoor && !anyCoupler && !hasDirLamp) {
                    WorkbenchAssets wb = new WorkbenchAssets(cfg, assets, false);
                    if (!wb.textureHashes.isEmpty()) {
                        if (wbHashSet == null) wbHashSet = new java.util.LinkedHashSet<>();
                        wbHashSet.addAll(wb.textureHashes);
                    }
                    long readyMask = wb.readyMask;
                    long cfgSig = cfg.renderSignature();
                    String geomId = "hexie:wb_cfg:" + Long.toHexString(cfgSig) + "_" + Long.toHexString(readyMask) + (wb.complete ? "" : "~pending");
                    WorkbenchSplitMeta meta = resolveWorkbenchSplitMeta(builder, geomId, assets,
                            () -> CustomSceneEmitter.buildWorkbenchSplitMeshes(
                                    geomId, 1L, cfg, 0.0f, wb::meshForHash, wb::hasTexture));
                    rigidParts.addAll(buildWorkbenchPartRefs(
                            geomId, meta, RenderPose.translated(cell.x(), cell.y(), cell.z()), true, true));
                    rigidSig = rigidSig * 31L + (cfgSig * 31L + readyMask) ^ cell.hashCode();
                    continue;
                }
                if (!nestedDoor && !hasDirLamp) {
                    // Split static-only roots into rigid_attach while top-level DOOR and COUPLER roots emit as moving children!
                    if (hasVisibleStaticRoots(cfg, false)) {
                        WorkbenchAssets wb = new WorkbenchAssets(cfg, assets, true);
                        if (!wb.textureHashes.isEmpty()) {
                            if (wbHashSet == null) wbHashSet = new java.util.LinkedHashSet<>();
                            wbHashSet.addAll(wb.textureHashes);
                        }
                        long readyMask = wb.readyMask;
                        long sSig = workbenchStaticSignature(cfg, false);
                        String staticGeomId = "hexie:wb_st:" + Long.toHexString(sSig) + "_" + Long.toHexString(readyMask) + (wb.complete ? "" : "~pending");
                        WorkbenchSplitMeta meta = resolveWorkbenchSplitMeta(builder, staticGeomId, assets,
                                () -> CustomSceneEmitter.buildWorkbenchStaticSplitMeshes(
                                        staticGeomId, 1L, cfg, true, false, false,
                                        0.5, 0.0, 0.5, wb::meshForHash, wb::hasTexture));
                        rigidParts.addAll(buildWorkbenchPartRefs(
                                staticGeomId, meta, RenderPose.translated(cell.x(), cell.y(), cell.z()), true, true));
                        rigidSig = rigidSig * 31L + (sSig * 31L + readyMask) ^ cell.hashCode();
                    }
                    nonRigid.add(dce);
                    continue;
                }
                nonRigid.add(dce);
                continue;
            }

            // Custom rendered doors: merge static door frames into rigid_attach while moving leaves stay in nonRigid!
            if (isCustomRenderedDoorPath(path)) {
                if (!"upper".equalsIgnoreCase(props.get("half"))) {
                    Optional<DoorCellData> doorData = b.payloadAs(DoorCellData.class);
                    boolean leftSide = !"right".equalsIgnoreCase(props.get("hinge"));
                    boolean hasFrame = supportsPassengerDoorFrame(path) && doorData.map(DoorCellData::passengerFrame).orElse(true);
                    List<ModelPartRef> frameParts = emitDoorFrameParts(path, facing, leftSide, hasFrame);
                    if (!frameParts.isEmpty()) {
                        RenderPose cellShift = RenderPose.translated(cell.x(), cell.y(), cell.z());
                        for (int pi = 0, pn = frameParts.size(); pi < pn; pi++) {
                            ModelPartRef fp = frameParts.get(pi);
                            RenderPose posed = fp.localPose().equals(RenderPose.IDENTITY)
                                    ? cellShift : cellShift.compose(fp.localPose());
                            rigidParts.add(new ModelPartRef(fp.geometryId(), fp.materialId(), posed, fp.params()));
                        }
                        rigidSig = rigidSig * 31L + Objects.hash(cell, "dframe", path, facing.ordinal(), leftSide, hasFrame);
                    }
                    nonRigid.add(dce);
                }
                continue;
            }

            // SS7D Head: merge static side plates into rigid_attach while wipers & coupler hook stay in nonRigid!
            if ("ss7d_head".equals(path)) {
                HeadCellData.Ss7dHead ss7d = b.payloadAs(HeadCellData.Ss7dHead.class)
                        .orElse(HeadCellData.Ss7dHead.DEFAULT);
                if (ss7d.hasSidePlates()) {
                    RenderPose sidePose = RenderPose.translated(cell.x(), cell.y(), cell.z())
                            .compose(SignageSurfaceEmitter.blockFacingPose(new Cell(0, 0, 0), facing));
                    rigidParts.add(new ModelPartRef(
                            CouplerRenderEmitter.SS7D_HEAD_SIDE_PLATES, "cutout", sidePose, InstanceParams.DEFAULT));
                    rigidSig = rigidSig * 31L + Objects.hash(cell, "ss7d_plates", facing.ordinal());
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

            // Driving consoles: merge static sub-parts (buttons and DMI housings) into bodyGid
            // while ONLY genuinely moving handles/levers stay in nonRigid!
            if (path.endsWith("_driving_console")) {
                ConsoleKind kind = ConsoleKind.fromBlockPath(path);
                if (kind != ConsoleKind.CRH2A_STANDARD) {
                    List<ModelPartRef> staticParts = DrivingConsoleVisualEmitter.emitConsoleStaticParts(kind, facing);
                    if (!staticParts.isEmpty()) {
                        RenderPose cellShift = RenderPose.translated(cell.x(), cell.y(), cell.z());
                        for (int pi = 0, pn = staticParts.size(); pi < pn; pi++) {
                            ModelPartRef sp = staticParts.get(pi);
                            RenderPose posed = sp.localPose().equals(RenderPose.IDENTITY)
                                    ? cellShift : cellShift.compose(sp.localPose());
                            rigidParts.add(new ModelPartRef(sp.geometryId(), sp.materialId(), posed, sp.params()));
                        }
                        rigidSig = rigidSig * 31L + Objects.hash(cell, "cab_static", kind.ordinal(), facing.ordinal());
                    }
                    nonRigid.add(dce);
                }
                continue;
            }

            // Keep ONLY genuinely dynamic/animated/live-PIS cells in nonRigid!
            if (isBlockStateDoor(path) || isObjEndFacePath(path)
                    || EndFaceDeformEmitter.isSupportedEndFace(path)
                    || "crh1a_head".equals(path)
                    || "cr200j_front".equals(path)
                    || isLivePisCell(path, props)) {
                nonRigid.add(dce);
            }
        }

        List<ModelPartRef> immutableRigidParts = rigidParts.isEmpty() ? List.of() : List.copyOf(rigidParts);
        long finalRigidSig = rigidParts.isEmpty() ? 0L : (rigidSig ^ (rigidParts.size() * 0x9E3779B97F4A7C15L));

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
                if (assets.hasDecalTexture(se.decal().imageHash())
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
                immutableRigidParts, finalRigidSig, stickeredPaintGid, stickeredPaintFrame, stickeredPaintOpenings,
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
            if (dce.arm() != null) continue;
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
                emitPanelMarkings(temp, keys, cellId, bodyGid, cell, facing, b, vmpOpt.get(), triangleSource);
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

    private CoupledPartner resolveWorkbenchCouplerPartnerCached(
            long cacheKey,
            UUID carId,
            RenderPose myPose,
            Cell cell,
            WorkbenchCouplerArm myWbCoupler,
            TrainComposition composition,
            Map<UUID, RenderPose> interpolatedAllPoses,
            Function<UUID, Map<Cell, BlockStateData>> partnerCellsLookup) {
        if (composition == null || interpolatedAllPoses == null || partnerCellsLookup == null
                || myWbCoupler == null || composition.orderedCarriages().size() < 2) {
            return null;
        }
        String cacheTag = "wb_cpl:" + myWbCoupler.rootId();
        RenderPose ownPose = interpolatedAllPoses.get(carId);
        CachedPartnerEntry cached = partnerCache.get(cacheKey);
        if (cached != null && cached.composition() == composition && cached.facing() == myWbCoupler.facing()
                && cached.path().equals(cacheTag) && cached.ownPose().equals(ownPose)) {
            UUID partner = cached.result().partnerCarId();
            if (cached.partnerPose().equals(interpolatedAllPoses.get(partner))
                    && cached.partnerCells() == partnerCellsLookup.apply(partner)) {
                return cached.result();
            }
        }
        CoupledPartner resolved = resolveCoupledPartner(
                carId, myPose, cell, "model_workbench", myWbCoupler.facing(), myWbCoupler,
                composition, interpolatedAllPoses, partnerCellsLookup);
        if (resolved == null) {
            partnerCache.remove(cacheKey);
        } else {
            UUID partner = resolved.partnerCarId();
            partnerCache.put(cacheKey, new CachedPartnerEntry(composition, cacheTag, myWbCoupler.facing(), ownPose,
                    interpolatedAllPoses.get(partner), partnerCellsLookup.apply(partner), resolved));
        }
        return resolved;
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
        RenderPose ownPose = interpolatedAllPoses.get(carId);
        CachedPartnerEntry cached = partnerCache.get(cacheKey);
        if (cached != null && cached.composition() == composition && cached.facing() == facing
                && cached.path().equals(myPath) && cached.ownPose().equals(ownPose)) {
            UUID partner = cached.result().partnerCarId();
            if (cached.partnerPose().equals(interpolatedAllPoses.get(partner))
                    && cached.partnerCells() == partnerCellsLookup.apply(partner)) {
                return cached.result();
            }
        }
        CoupledPartner resolved = resolveCoupledPartner(
                carId, myPose, cell, myPath, facing, composition, interpolatedAllPoses, partnerCellsLookup);
        if (resolved == null) {
            // A pose or a body may arrive later without changing the composition.
            partnerCache.remove(cacheKey);
        } else {
            UUID partner = resolved.partnerCarId();
            partnerCache.put(cacheKey, new CachedPartnerEntry(composition, myPath, facing, ownPose,
                    interpolatedAllPoses.get(partner), partnerCellsLookup.apply(partner), resolved));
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

        if (vmpOpt.isPresent()) {
            emitPanelMarkings(builder, liveSurfaces, cellId, bodyGid, cell, facing, b, vmpOpt.get(), ctx.triangleSource());
        }
    }

    private void emitPanelMarkings(RenderSubmission.Builder builder, Set<String> liveSurfaces, String cellId,
                                   long bodyGid, Cell cell, Face facing, BlockStateData block,
                                   SignageCellData.VehicleMarkingPanel panel, PartTriangleSource triangles) {
        if (!panel.hasMarkings() || !"0".equals(block.propertyOrDefault("part", "0"))) return;
        String path = block.blockId().path();
        boolean rightHinge = "right".equalsIgnoreCase(block.properties().get("hinge"));
        AABB area = resolveMarkingBounds(path, rightHinge);
        int slots = PanelAttachmentPicker.markingSlots(area);
        PanelMarkingProfile profile = PanelMarkingProfile.inferFromModelName(path);
        String sid = "cmrk_" + cellId;
        long rev = nextSurfaceRev(sid, Objects.hash(panel, block.blockId(), block.properties()), liveSurfaces);
        emitCachedSurface(builder, sid, rev, () -> {
            // All bounds and depths are in the NORTH panel frame. Apply the block yaw exactly once.
            RenderPose root = SignageSurfaceEmitter.blockFacingPose(cell, facing);
            if (block.blockId().isHexie() && BUILTIN_MARKING_PANEL_NORTH_BOUNDS.containsKey(path)) {
                // The continuous exterior matches the panel picker, including across window gaps
                // and where a wide emblem extends past the root block's mesh.
                return SignageSurfaceEmitter.buildVehicleMarkingSurface(
                        sid, bodyGid, rev, root, area, slots, profile, panel);
            }
            BlockStateData local = block.properties().containsKey("facing")
                    ? block.withProperty("facing", "north") : block;
            return SignageSurfaceEmitter.buildVehicleMarkingSurface(sid, bodyGid, rev, root, area, slots,
                    profile, panel, triangles, CarriageRenderEmitter.blockStateGeometryId(local), "cutout");
        });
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
        return resolveCoupledPartner(carId, myPose, cell, myPath, facing, null,
                composition, interpolatedAllPoses, partnerCellsLookup);
    }

    private CoupledPartner resolveCoupledPartner(
            UUID carId,
            RenderPose myPose,
            Cell cell,
            String myPath,
            Face facing,
            WorkbenchCouplerArm myWbCoupler,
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
        Vec cellWorld = ownPose.transformPoint(myWbCoupler != null
                ? myWbCoupler.pivotInCarBody()
                : new Vec(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5));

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
        CatalogArm partnerArm = null;
        WorkbenchCouplerArm partnerWbCoupler = null;
        Face pFacing = null;
        String pPath = "";
        String pVariant = "original";
        double bestDistSq = PARTNER_MAX_COUPLER_DIST_SQ;

        for (int ci = 0, cn = partnerCouplers.size(); ci < cn; ci++) {
            DynamicCellEntry dce = partnerCouplers.get(ci);
            BlockStateData bd = dce.state();
            Cell c2 = dce.cell();
            WorkbenchCouplerArm wb2 = dce.wbCoupler();
            Face f2 = wb2 != null ? wb2.facing() : dce.facing();
            Vec c2OutWorld = pCarPose.rotation().normalize().rotate(outwardVector(f2));
            if (c2OutWorld.dot(outwardWorld) > -0.25) continue;
            Vec c2World = pCarPose.transformPoint(wb2 != null
                    ? wb2.pivotInCarBody()
                    : new Vec(c2.x() + 0.5, c2.y() + 0.5, c2.z() + 0.5));
            double d2 = c2World.subtract(cellWorld).lengthSquared();
            if (d2 < bestDistSq) {
                bestDistSq = d2;
                pCell = c2;
                partnerArm = dce.arm();
                partnerWbCoupler = wb2;
                pFacing = f2;
                pPath = bd.blockId().path();
                pVariant = bd.properties().getOrDefault("variant", "original");
            }
        }
        if (pCell == null) return null;

        BellowsDeformation.PartnerMount blockLocalMount = BellowsDeformation.PartnerMount.between(
                ownPose, cell, facing, pCarPose, pCell, pFacing);

        CatalogArm myArm = null;
        if (myWbCoupler == null) {
            var index = cellIndexByCarriage.get(carId);
            if (index != null) {
                for (var candidate : index.couplerAndEndFaceCells()) {
                    if (candidate.wbCoupler() == null && candidate.cell().equals(cell)) {
                        myArm = candidate.arm();
                        break;
                    }
                }
            }
        }
        Vec myPivotInMyBody = myWbCoupler != null
                ? myWbCoupler.pivotInCarBody()
                : rotatedBlockPoint(cell, facing,
                        myArm == null ? CouplerRenderEmitter.armPivotForBlock(myPath) : myArm.pivot());
        Vec myPivotWorld = ownPose.transformPoint(myPivotInMyBody);
        Vec pPivotInPBody = partnerWbCoupler != null
                ? partnerWbCoupler.pivotInCarBody()
                : rotatedBlockPoint(pCell, pFacing,
                        partnerArm == null ? CouplerRenderEmitter.armPivotForBlock(pPath) : partnerArm.pivot());
        Vec pPivotWorld = pCarPose.transformPoint(pPivotInPBody);
        Vec chord = pPivotWorld.subtract(myPivotWorld);
        Vec contactWorld;
        if (chord.dot(outwardWorld) > 1e-4) {
            double myArmLen = myWbCoupler != null
                    ? myWbCoupler.length()
                    : (myArm == null ? armLengthForCoupler(myPath) : myArm.length());
            double pArmLen = partnerWbCoupler != null
                    ? partnerWbCoupler.length()
                    : (partnerArm == null ? armLengthForCoupler(pPath) : partnerArm.length());
            double denom = myArmLen + pArmLen;
            double fraction = denom > 1e-6 ? (myArmLen / denom) : 0.5;
            contactWorld = myPivotWorld.add(chord.scale(fraction));
        } else {
            Vec pContactInPBody = partnerWbCoupler != null
                    ? partnerWbCoupler.contactInCarBody()
                    : rotatedBlockPoint(pCell, pFacing,
                            partnerArm == null ? contactPointForCoupler(pPath) : partnerArm.contact());
            contactWorld = pCarPose.transformPoint(pContactInPBody);
        }
        Vec pContactInMyBody = ownPose.rotation().normalize().conjugate()
                .rotate(contactWorld.subtract(ownPose.translation()));
        return new CoupledPartner(bestNeighbor, pPath, pVariant, blockLocalMount, pContactInMyBody);
    }

    // ==================== Live Coupler Pose Query (Single Source of Truth for Client Picking) ====================

    public record CouplerLivePose(
            double floorOffset,
            float coverProgress,
            double armYawRadians,
            float rescueKnuckleProgress) {}

    /**
     * Reads the exact live animation state (floor offset, cover/knuckle progress, swung arm yaw, and
     * rescue knuckle progress) for a standalone coupler cell directly from this emitter's active caches.
     */
    public CouplerLivePose liveCouplerPose(
            UUID carId, Cell cell, BlockStateData state, float partialTick, long gameTimeTicks) {
        CachedCarriageRigidBundle rigid = carId != null ? rigidBundleByCarriage.get(carId) : null;
        double floorOffset = rigid != null && Double.isFinite(rigid.floorOffset) ? rigid.floorOffset : 0.0;
        Face facing = BlockStateData.parseHorizontalFace(state.propertyOrDefault("facing", "north"));
        boolean open = state.booleanProperty("open", false);
        String path = state.blockId().path();
        String modelId = defaultCouplerModelId(path);
        boolean isCovered = modelId.contains("crh2_auto") || modelId.contains("crh2a_auto") || modelId.contains("tightlock");
        long gid = ActionGroupId.forCoupler(carId, cellKey(cell));
        boolean coupled = Boolean.TRUE.equals(couplerCoupledState.get(gid));
        float fallbackProg = isCovered ? (open ? 1.0f : 0.0f) : (coupled ? 0.0f : (open ? 1.0f : 0.0f));
        float prog = sampleChaser(gid, fallbackProg, partialTick);
        Double aimYaw = couplerAimYaw.get(gid);
        double yaw = aimYaw != null && Double.isFinite(aimYaw) ? aimYaw : facingYawRadians(facing);
        Optional<CouplerCellData> couplerData = state.payloadAs(CouplerCellData.class);
        CouplerCellData.AdapterRecord adapter = couplerData.flatMap(CouplerCellData::adapter).orElse(null);
        float adapterKnuckle = coupled
                ? 0.0f
                : couplerData.flatMap(CouplerCellData::rescueKnuckle)
                        .map(rk -> rk.progress(gameTimeTicks, partialTick))
                        .orElse(adapter != null ? 1.0f : prog);
        return new CouplerLivePose(floorOffset, prog, yaw, adapterKnuckle);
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

    static List<ModelPartRef> emitWorldCouplerDynamicParts(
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
        out.addAll(CouplerRenderEmitter.emitAdapterStack(adapter, canonicalCouplerModelForPath(modelId), rootContact, adapterKnuckleProgress));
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

    float workbenchDoorProgress(UUID car, Cell cell, BlockStateData state, float partial) {
        boolean open = state.booleanProperty("open", state.payloadAs(ModelWorkbenchCellData.class)
                .map(ModelWorkbenchCellData::doorOpen).orElse(false));
        return sampleChaser(ActionGroupId.forMovingPart(car, "wb:" + cellKey(cell)), open ? 1f : 0f, partial);
    }

    /** Read only the same frames submitted to the renderer. Never advance a chaser during picking. */
    void pickMovingParts(UUID car, Cell cell, BlockStateData state, MovingPartRay ray) {
        String path = state.blockId().path();
        if (!state.blockId().isHexie()) {
            testFrames(cell, path, ray, ActionGroupId.forCoupler(car, cellKey(cell)));
            return;
        }
        if (isCustomRenderedDoorPath(path) || isBlockStateDoor(path)) {
            if (!isBlockStateDoor(path) && "upper".equals(state.properties().get("half"))) return;
            testFrames(cell, path, ray, ActionGroupId.forMovingPart(car, "door:" + cellKey(cell)));
        } else if (isObjEndFacePath(path)) {
            testFrames(cell, path, ray, ActionGroupId.forMovingPart(car, "endface:" + cellKey(cell)));
        } else if (EndFaceDeformEmitter.isSupportedEndFace(path)) {
            if (EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)) {
                testFrames(cell, path, ray, EndFaceDeformEmitter.endFaceGroupId(car, "ef_door:" + cellKey(cell)));
            }
            testFrames(cell, path, ray, ActionGroupId.forCoupler(car, "ef_arm:" + cellKey(cell)));
        } else if ("crh1a_head".equals(path)) {
            testFrames(cell, path, ray, ActionGroupId.forMovingPart(car, "crh1head:" + cellKey(cell)));
            testFrames(cell, path, ray, ActionGroupId.forCoupler(car, "crh1arm:" + cellKey(cell)));
        } else if ("ss7d_head".equals(path)) {
            testFrames(cell, path, ray, ActionGroupId.forCoupler(car, "ss7d_hook:" + cellKey(cell)));
        } else if ("model_workbench".equals(path)) {
            var data = state.payloadAs(ModelWorkbenchCellData.class).orElse(null);
            if (data != null) for (var root : data.roots()) {
                if (root.visible() && root.nodeType() == ModelWorkbenchCellData.NodeType.DOOR) {
                    testFrames(cell, path, ray, ActionGroupId.forMovingPart(car, "wb_door:" + cellKey(cell) + ":" + root.id()));
                } else if (root.visible() && root.nodeType() == ModelWorkbenchCellData.NodeType.COUPLER) {
                    testFrames(cell, path, ray, ActionGroupId.forMovingPart(car, "wb_cpl:" + cellKey(cell) + ":" + root.id()));
                }
            }
        }
    }

    private void testFrames(Cell cell, String path, MovingPartRay ray, long gid) {
        CachedAnimFrames group = animFramesCache.get(gid);
        if (group != null) for (var frame : group.frames) ray.test(cell, path, frame);
    }

    float ss7dKnuckleProgress(UUID car, Cell cell, boolean open, float partialTick) {
        return sampleChaser(ActionGroupId.forCoupler(car, "ss7d_hook:" + cellKey(cell)), open ? 1f : 0f, partialTick);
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
                gid, bodyGid,
                bodyGid == ActionGroupFrame.ROOT_PARENT
                        ? ActionGroupFrame.GroupKind.STATIC_WORLD
                        : ActionGroupFrame.GroupKind.ATTACHMENT,
                rev,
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
                gid, bodyGid,
                bodyGid == ActionGroupFrame.ROOT_PARENT
                        ? ActionGroupFrame.GroupKind.STATIC_WORLD
                        : ActionGroupFrame.GroupKind.ATTACHMENT,
                rev,
                RenderPose.translated(cell.x(), cell.y(), cell.z()),
                Optional.empty(),
                List.of(ModelPartRef.of(baseGeom + BOGEY_BOLSTER_SUFFIX, "cutout", bolsterPose)),
                InstanceParams.DEFAULT));
    }

    private static String shortId(UUID id) {
        return id.toString();
    }
}
