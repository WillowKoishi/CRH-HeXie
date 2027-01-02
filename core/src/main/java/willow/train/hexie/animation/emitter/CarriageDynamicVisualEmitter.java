package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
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
import willow.train.hexie.animation.emitter.CarriagePartners.CoupledPartner;
import willow.train.hexie.animation.emitter.DynamicCellIndex.DynamicCellEntry;
import willow.train.hexie.animation.emitter.DynamicCellIndex.TickTarget;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.animation.graph.CarriageRenderEmitter;
import willow.train.hexie.animation.part.DoorKinematics;
import willow.train.hexie.animation.part.DoorRenderEmitter;
import willow.train.hexie.animation.part.LinearChaser;
import willow.train.hexie.animation.part.WiperAndPartKinematics;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.custom.sticker.DecalWindows;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.space.payload.OmniConsoleCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.DoorCellData;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchScene;
import willow.train.hexie.base.space.payload.WorkbenchScene.DoorTiming;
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
import willow.train.hexie.custom.freeplace.LuggageRackMesh;
import willow.train.hexie.custom.freeplace.LuggageRackDisplay;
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
import willow.train.hexie.traincontrol.cab.CtcsProfile;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.DmiState;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2DmiSurface;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleBinaryCodec;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleVisualEmitter;

/**
 * Emits live carriage components from a shared body layout and the latest motion state.
 * Animation controllers advance on ticks. Rendering samples them at the frame's partial tick.
 * The layout index and adjacent-car contacts have separate invalidation lifetimes.
 */
public final class CarriageDynamicVisualEmitter {
    public static final float COUPLER_STEP = 0.10f;
    public static final double DMI_CULL_RANGE_METERS = 28.0;
    public static final double DMI_CULL_RANGE_SQ = DMI_CULL_RANGE_METERS * DMI_CULL_RANGE_METERS;
    public static final double PIS_SCROLL_CULL_METERS = 48.0;
    public static final double PIS_SCROLL_CULL_SQ = PIS_SCROLL_CULL_METERS * PIS_SCROLL_CULL_METERS;
    public static final int DEFAULT_WORKBENCH_DOOR_DURATION_TICKS = WorkbenchScene.DEFAULT_DOOR_TICKS;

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
    public static final String BOGEY_BOLSTER_SUFFIX = BogeyRenderEmitter.BOLSTER_SUFFIX;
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

        /** Live control positions map for custom driving consoles (synced via HANDLE_STATE_S2C). */
        default Map<String, Integer> forOmniConsole(UUID trainId, UUID carriageId, Cell cell, BlockStateData state) {
            return state.payloadAs(OmniConsoleCellData.class)
                    .map(cc -> cc.cabState().controlValues())
                    .orElse(Map.of());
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

        /** Can bind a material before its image is present and update the pixels independently. */
        default boolean streamWorkbenchMeshes() { return false; }

        default boolean hasDecalTexture(String hash) { return hasTexture(hash); }

        default RenderPose windowPose(Cell cell, BlockStateData state, String key) { return null; }

        default boolean bindPaintFallback(PaintModelCache.Key key, String hash) { return false; }

        WorkbenchMeshData meshForHash(String hash);

        long assetGeneration();

        /** Opaque slot payload. Null leaves the slot to a platform-specific item renderer. */
        default LuggageRackDisplay rackItem(String cargo) { return null; }
        default long itemModelGeneration() { return assetGeneration(); }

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

    private record WorkbenchLampPartMeta(String geomId, WorkbenchModels.LampMode mode, float intensity) {}

    private record WorkbenchSplitMeta(boolean hasNormal, List<WorkbenchLampPartMeta> lamps) {}

    private final Map<UUID, DynamicCellIndex> cellIndexByCarriage = new HashMap<>();
    private static final class SurfaceState {
        long owner;
        long signature;
        long revision;
        boolean valid;
        VectorTextSurface cached;

        void invalidate() {
            cached = null;
            valid = false;
        }
    }

    private final Map<String, SurfaceState> surfaceStates = new HashMap<>();
    private final Map<Long, LinearChaser> chasers = new HashMap<>();
    private final Map<Long, Boolean> couplerCoupledState = new HashMap<>();
    private final Map<Long, Double> couplerAimYaw = new HashMap<>();
    private final Map<Long, WiperAndPartKinematics.Ss7dWiperController> ss7dWipers = new HashMap<>();
    private final Map<Long, WiperAndPartKinematics.Cr200jWiperChaser> cr200jWipers = new HashMap<>();
    private final Map<Long, HandleState> prevCabHandles = new HashMap<>();
    private final Map<Long, HandleState> currCabHandles = new HashMap<>();
    private final Map<Long, Map<String, Double>> prevCustomHandles = new HashMap<>();
    private final Map<Long, Map<String, Double>> currCustomHandles = new HashMap<>();
    private final Map<Long, Long> meshRevs = new HashMap<>();
    private final Map<Long, Long> groupSigs = new HashMap<>();
    private final Map<Long, Long> groupRevs = new HashMap<>();
    private final Map<UUID, CarriageFrame> previousFrames = new HashMap<>();
    private final Map<UUID, MealEmitter> meals = new HashMap<>();
    private CarriageFrame spareFrame;

    private record VisibleDesk(Cell cell, BlockStateData block, boolean shunting) {}

    // Moving a carriage normally changes transforms only. Keep the emitted order so
    // unchanged membership costs an array comparison, not a hash node per part per tick.
    private static final class CarriageFrame {
        private long[] groups = new long[16];
        private int count;
        final ArrayList<String> surfaces = new ArrayList<>();
        final ArrayList<VisibleDesk> desks = new ArrayList<>();
        CtcsProfile.Code cabSignal;
        String selectedSignalSource;
        boolean signalLit;

        void add(long id) {
            if (count == groups.length) groups = Arrays.copyOf(groups, count * 2);
            groups[count++] = id;
        }

        void clear() {
            count = 0;
            surfaces.clear();
            desks.clear();
            cabSignal = null;
            selectedSignalSource = null;
        }

        boolean sameGroups(CarriageFrame other) {
            return count == other.count && Arrays.equals(groups, 0, count, other.groups, 0, count);
        }

        Set<Long> removedGroups(CarriageFrame next) {
            Set<Long> removed = new HashSet<>(count * 4 / 3 + 1);
            for (int i = 0; i < count; i++) removed.add(groups[i]);
            if (next != null) {
                for (int i = 0; i < next.count; i++) removed.remove(next.groups[i]);
            }
            return removed;
        }
    }
    private static final class CachedStaticAttachment {
        BlockStateData srcState;
        long bodyGid;
        long assetGen;
        long stickSig;
        List<String> texHashes;
        DoorTiming doors;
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
        final DecalBatch projected;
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
                DecalBatch projected,
                List<CarriageAttachmentsMsg.AttachmentEntry> signageAttachments,
                List<BogeyAttachmentPayload> attachedBogeys,
                Set<Cell> stickeredCells,
                double attachedBogeyFloorOffset) {
            this.sourceAttachments = sourceAttachments;
            this.carWindows = carWindows;
            this.carDecals = carDecals;
            this.projected = projected;
            this.signageAttachments = signageAttachments;
            this.attachedBogeys = attachedBogeys;
            this.stickeredCells = stickeredCells;
            this.attachedBogeyFloorOffset = attachedBogeyFloorOffset;
        }

        double floorOffset(DynamicCellIndex index) {
            return Double.isFinite(attachedBogeyFloorOffset) ? attachedBogeyFloorOffset : index.cellsFloorOffset();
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
        final RackCargoEmitter cargo;
        final SuitcaseVisualEmitter floorSuitcases = new SuitcaseVisualEmitter();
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
                if (spec.revision() == Long.MIN_VALUE) complete = false;
                if (current != null && current.revision() == spec.revision()) continue;
                sink.putIfAbsent(spec.textureId(), spec);
                complete = false;
            }
            if (complete) confirmedTextures = retained;
        }

        CachedCarriageRigidBundle(RigidAssembly parts, long generation) {
            cellsRef = parts.index.sourceCells();
            attachmentsRef = parts.attachments.sourceAttachments;
            bodyGid = parts.bodyGid;
            assetGen = generation;
            floorOffset = parts.floorOffset;
            merge = parts.merge();
            stickeredPaintGid = parts.stickeredPaintGid;
            stickeredPaintFrame = parts.stickeredPaintFrame;
            stickeredPaintOpenings = parts.stickeredPaintOpenings;
            needBaseDefaults = parts.paintBatch != null;
            needRoofDefaults = parts.needRoofDef;
            needOmniDefaults = parts.needOmniDef;
            paintHashes = parts.paintReady == null ? List.of() : List.copyOf(parts.paintReady.keySet());
            wbHashes = parts.wbHashes == null ? List.of() : List.copyOf(parts.wbHashes);
            nonRigidCells = List.copyOf(parts.nonRigid);
            cargo = parts.racks.isEmpty() ? null : new RackCargoEmitter(parts.racks);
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

        boolean matchesSingle(long parent, long signature) {
            return stateSig == signature && parentGid == parent && frames.length == 1;
        }

        void finishInterpolation() {
            if (!hasActiveInterp) return;
            for (int i = 0, n = frames.length; i < n; i++) {
                ActionGroupFrame f = frames[i];
                if (f.previousMotionPose().isPresent()) {
                    frames[i] = new ActionGroupFrame(
                            f.groupId(), f.parentGroupId(), f.kind(), f.structureRevision(),
                            f.currentPose(), Optional.empty(), f.parts(), f.groupParams());
                }
            }
            hasActiveInterp = false;
        }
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
        return resolveOrBuildRigidBundle(carId, bodyGid, cellIndex, parsedAtt, safeAssets, builder).merge;
    }

    private final Map<Long, CachedStaticAttachment> staticAttachmentCache = new HashMap<>();
    private final Map<UUID, CachedCarriageAttachments> attachmentsCacheByCarriage = new HashMap<>();
    private final DecalWindows.Cache imageCuts = new DecalWindows.Cache();
    private final Map<UUID, CachedCarriageRigidBundle> rigidBundleByCarriage = new HashMap<>();
    private final Map<UUID, CachedCarriageStaticSignage> staticSignageByCarriage = new HashMap<>();
    private final Map<Long, CachedAnimFrames> animFramesCache = new HashMap<>();
    private final CarriagePartners partners = new CarriagePartners(this::indexForCarriage);
    private final Set<String> emittedSharedProceduralGeomIds = new HashSet<>();
    private final PaintModelCache paintModels = new PaintModelCache();
    private final Map<String, WorkbenchSplitMeta> workbenchSplitMetaCache = new HashMap<>();
    private final Map<UUID, List<TickTarget>> activeTargets = new HashMap<>();

    public CarriageDynamicVisualEmitter() {}

    /** Rebuild text after a resource reload, preserving the monotonic revision for each surface. */
    public void invalidateStaticSignage() {
        staticSignageByCarriage.clear();
        surfaceStates.values().forEach(SurfaceState::invalidate);
    }

    public void clear() {
        cellIndexByCarriage.clear();
        surfaceStates.clear();
        staticAttachmentCache.clear();
        attachmentsCacheByCarriage.clear();
        imageCuts.clear();
        rigidBundleByCarriage.clear();
        staticSignageByCarriage.clear();
        animFramesCache.clear();
        partners.clear();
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
        prevCustomHandles.clear();
        currCustomHandles.clear();
        meshRevs.clear();
        groupSigs.clear();
        groupRevs.clear();
        previousFrames.clear();
        meals.clear();
        spareFrame = null;
        activeTargets.clear();
    }

    public void removeCarriage(UUID carriageId, RenderSubmission.Builder builder) {
        if (carriageId == null) return;
        cellIndexByCarriage.remove(carriageId);
        attachmentsCacheByCarriage.remove(carriageId);
        rigidBundleByCarriage.remove(carriageId);
        staticSignageByCarriage.remove(carriageId);
        meals.remove(carriageId);
        CarriageFrame children = previousFrames.remove(carriageId);
        if (children != null) {
            for (Long gid : children.removedGroups(null)) {
                if (builder != null) {
                    builder.removeGroup(gid);
                }
                evictChildState(gid);
            }
            children.surfaces.forEach(surfaceStates::remove);
        }
        List<TickTarget> targets = activeTargets.remove(carriageId);
        if (targets != null) {
            for (TickTarget target : targets) evictChildState(target.groupId());
        }
    }

    private void evictChildState(long gid) {
        staticAttachmentCache.remove(gid);
        animFramesCache.remove(gid);
        partners.remove(gid);
        chasers.remove(gid);
        couplerCoupledState.remove(gid);
        couplerAimYaw.remove(gid);
        ss7dWipers.remove(gid);
        cr200jWipers.remove(gid);
        prevCabHandles.remove(gid);
        currCabHandles.remove(gid);
        prevCustomHandles.remove(gid);
        currCustomHandles.remove(gid);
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
        return isPaint(p)
                || isFreePlaceBlock(b)
                || "suitcase".equals(p)
                || "model_workbench".equals(p)
                || isCustomRenderedDoorPath(p)
                || isBlockStateDoor(p)
                || "articulated_seat".equals(p)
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
        return patchImpact(before, patch, null);
    }

    /** External door leaves are eligible only when a live actor owns their animation.
     * A change to the material, hinge, position, neighboring model or payload still needs a full bake. */
    public static PatchImpact patchImpact(CarriageBody<?> before, CellPatch patch,
                                          java.util.function.Predicate<BlockStateData> actorDoor) {
        return AnimationChanges.impact(before, patch, actorDoor);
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

    private static boolean isCoveredCoupler(String modelId) {
        return modelId.contains("crh2_auto") || modelId.contains("crh2a_auto") || modelId.contains("tightlock");
    }

    public static String defaultCouplerModelId(String path) {
        if (path == null) return CouplerAdapterRules.KNUCKLE_MODEL;
        return STANDALONE_COUPLER_MODELS.getOrDefault(path, CouplerAdapterRules.KNUCKLE_MODEL);
    }

    public static boolean isFreePlacePath(String path) {
        return path != null && isFreePlaceId(BlockId.hexie(path));
    }

    private static boolean isFreePlaceId(BlockId id) {
        return switch (id.path()) {
            case "free_place", "carriage25g_ac_kld29", "carriage25g_ac_kld40" -> true;
            default -> {
                var model = FreePlaceModel.findByBlockId(id).orElse(null);
                yield model != null && !model.seat();
            }
        };
    }

    public static boolean isFreePlaceBlock(BlockStateData b) {
        if (b == null || b.isAir()) return false;
        if (b.payloadAs(FreePlaceCellData.class).isPresent()) return true;
        return b.blockId().isHexie() && isFreePlaceId(b.blockId());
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

    public static boolean hasAnyDoorNode(ModelWorkbenchCellData data) {
        return data != null && data.doorTiming().hasDoors();
    }

    public static int maxDoorDurationTicks(ModelWorkbenchCellData data) {
        return data == null ? DEFAULT_WORKBENCH_DOOR_DURATION_TICKS : data.doorTiming().durationTicks();
    }

    public static boolean hasAnyDoorNode(WorkbenchModels.SceneConfig cfg) {
        return cfg != null && cfg.doorTiming().hasDoors();
    }

    public static int maxDoorDurationTicks(WorkbenchModels.SceneConfig cfg) {
        return cfg == null ? DEFAULT_WORKBENCH_DOOR_DURATION_TICKS : cfg.doorTiming().durationTicks();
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

    @FunctionalInterface
    private interface WorkbenchBuild {
        CustomSceneEmitter.WorkbenchSplitMeshes build(String id, Function<String, WorkbenchMeshData> lookup);
    }

    // Keep a block's action group intact. Only the immutable pieces inside it arrive independently.
    private List<ModelPartRef> workbenchParts(
            RenderSubmission.Builder builder, AssetAvailability assets, WorkbenchAssets wb,
            String kind, long signature, WorkbenchModels.Node root, boolean includeCouplers,
            RenderPose pose, boolean carriage, boolean leading, WorkbenchBuild build) {
        if (!assets.streamWorkbenchMeshes()) {
            String id = wb.geometryId(kind, signature, includeCouplers);
            var meta = resolveWorkbenchSplitMeta(builder, id, assets, () -> build.build(id, wb::meshForHash));
            return buildWorkbenchPartRefs(id, meta, pose, carriage, leading);
        }
        // The role and scene signature include node transforms, style, lamp mode and pivot.
        // A late window, coupler or texture must never recompile the already visible body.
        Set<String> hashes = root == null ? wb.staticMeshes : wb.meshesByRoot.getOrDefault(root.id(), Set.of());
        String prefix = "hexie:wb_" + kind + ":" + Long.toHexString(signature) + "_part_";
        var parts = new ArrayList<ModelPartRef>(hashes.size());
        for (String hash : hashes) {
            var mesh = WorkbenchModels.Node.BUILTIN_CUBE_HASH.equals(hash)
                    ? WorkbenchMeshData.BUILTIN_CUBE : wb.meshForHash(hash);
            if (mesh.isEmpty()) continue;
            String id = prefix + hash;
            var meta = workbenchSplitMetaCache.get(id);
            if (meta == null) {
                // An ordinary part has exactly one bucket. Restore it before generating any triangles.
                if (!wb.lampMeshes.contains(hash) && assets.hasCompiledGeometry(id, 1L)) {
                    meta = new WorkbenchSplitMeta(true, List.of());
                    workbenchSplitMetaCache.put(id, meta);
                } else {
                    meta = resolveWorkbenchSplitMeta(builder, id, assets,
                            () -> build.build(id, new CustomSceneEmitter.WorkbenchAsset(hash, mesh)));
                }
            }
            parts.addAll(buildWorkbenchPartRefs(id, meta, pose, carriage, leading));
        }
        return List.copyOf(parts);
    }

    private WorkbenchSplitMeta resolveWorkbenchSplitMeta(
            RenderSubmission.Builder builder,
            String baseGeomId,
            AssetAvailability assets,
            java.util.function.Supplier<CustomSceneEmitter.WorkbenchSplitMeshes> supplier) {
        boolean temporary = baseGeomId.contains("~pending");
        WorkbenchSplitMeta cached = workbenchSplitMetaCache.get(baseGeomId);
        if (cached != null) return cached;
        CustomSceneEmitter.WorkbenchSplitMeshes split = supplier.get();
        boolean hasNormal = split.normalMesh() != null && !split.normalMesh().isEmpty();
        if (hasNormal && (temporary || emittedSharedProceduralGeomIds.add(baseGeomId))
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
                if ((temporary || emittedSharedProceduralGeomIds.add(lampGeomId))
                        && !assets.hasCompiledGeometry(lampGeomId, 1L)) {
                    builder.addProceduralMesh(b.mesh());
                }
                list.add(new WorkbenchLampPartMeta(lampGeomId, b.mode(), b.intensity()));
            }
            lampMetas = list.isEmpty() ? List.of() : List.copyOf(list);
        }
        WorkbenchSplitMeta meta = new WorkbenchSplitMeta(hasNormal, lampMetas);
        // A partial preview can be reclaimed as soon as its last source is replaced.
        if (!temporary) workbenchSplitMetaCache.put(baseGeomId, meta);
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
        private final Map<String, Set<String>> meshesByRoot = new LinkedHashMap<>();
        private final Set<String> staticMeshes = new java.util.LinkedHashSet<>();
        private final Set<String> lampMeshes = new HashSet<>();
        final List<String> textureHashes;
        final long readyMask;
        final boolean complete;

        private String geometryId(String part, long signature, boolean includeCouplers) {
            return "hexie:wb_" + part + ":" + Long.toHexString(signature) + "_" + Long.toHexString(readyMask)
                    + (includeCouplers ? "_c" : "") + (complete ? "" : "~pending");
        }

        public WorkbenchAssets(WorkbenchModels.SceneConfig cfg, AssetAvailability assets, boolean staticOnly) {
            for (var root : cfg.roots()) {
                if (staticOnly && root.nodeType() != WorkbenchModels.NodeType.STATIC) continue;
                Set<String> hashes = null;
                if (assets.streamWorkbenchMeshes()) {
                    hashes = root.nodeType() == WorkbenchModels.NodeType.STATIC ? staticMeshes
                            : meshesByRoot.computeIfAbsent(root.id(), ignored -> new java.util.LinkedHashSet<>());
                }
                collect(root, 0, assets, hashes, false);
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

        private void collect(WorkbenchModels.Node node, int depth, AssetAvailability assets,
                             Set<String> hashes, boolean lamp) {
            if (node == null || !node.visible() || depth > WorkbenchModels.Node.MAX_DEPTH) return;
            String hash = node.meshHash();
            lamp |= node.lampSpec().isEnabled();
            if (hashes != null && !node.group() && !hash.isEmpty()) {
                hashes.add(hash);
                if (lamp) lampMeshes.add(hash);
            }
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
            for (var child : node.children()) collect(child, depth + 1, assets, hashes, lamp);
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

    private DynamicCellIndex indexForCarriage(UUID carId, Map<Cell, BlockStateData> cells) {
        Map<Cell, BlockStateData> source = cells != null ? cells : Map.of();
        DynamicCellIndex cached = existingIndex(carId);
        if (cached != null && cached.sourceCells() == source) return cached;
        var built = buildIndex(carId, source);
        publishIndex(carId, built);
        return built;
    }

    DynamicCellIndex existingIndex(UUID id) {
        DynamicCellIndex cached = cellIndexByCarriage.get(id);
        return cached != null && cached.current() ? cached : null;
    }

    boolean acceptPreparedIndex(UUID id, DynamicCellIndex prepared) {
        if (!prepared.current()) return false;
        publishIndex(id, prepared);
        return true;
    }

    private void publishIndex(UUID id, DynamicCellIndex next) {
        var previous = cellIndexByCarriage.get(id);
        if (previous != null) {
            boolean catalogChanged = previous.catalogSnapshot() != next.catalogSnapshot();
            if (!catalogChanged && previous.sourceCells() == next.sourceCells()) return;
            if (catalogChanged) partners.clear();
            rigidBundleByCarriage.remove(id);
        }
        cellIndexByCarriage.put(id, next);
    }

    static DynamicCellIndex buildIndex(UUID carId, Map<Cell, BlockStateData> cells) {
        return DynamicCellIndex.scan(carId, cells);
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
            java.util.function.Supplier<VectorTextSurface> supplier) {
        SurfaceState state = surfaceStates.get(sid);
        if (state.cached == null) state.cached = supplier.get();
        if (state.cached != null) builder.addVectorTextSurface(state.cached);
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
            CarriageFrame liveChildren) {
        // Child frame IDs belong to the renderer. The pose cache itself is keyed by the owner.
        liveChildren.add(baseGid);
        CachedAnimFrames cached = animFramesCache.get(baseGid);
        if (cached != null
                && cached.stateSig == stateSig
                && cached.parentGid == parentGid
                && (cached.anchorPose == anchorPose || cached.anchorPose.equals(anchorPose))) {
            long[] gids = cached.childGids;
            ActionGroupFrame[] frames = cached.frames;
            cached.finishInterpolation();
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
            CarriageFrame liveChildren) {
        liveChildren.add(gid);
        CachedAnimFrames cached = animFramesCache.get(gid);
        if (cached != null && cached.matchesSingle(parentGid, stateSig)
                && (cached.anchorPose == pose || cached.anchorPose.equals(pose))) {
            cached.finishInterpolation();
            builder.addGroup(cached.frames[0]);
            return;
        }
        long rev = nextRev(gid, structSig);
        List<ModelPartRef> parts = (cached != null && cached.frames.length == 1 && cached.frames[0].structureRevision() == rev)
                ? cached.frames[0].parts()
                : partsSupplier.get();
        if (parts == null || parts.isEmpty()) {
            return;
        }
        Optional<RenderPose> prevOpt = kind.allowsMotionInterpolation()
                ? previousPose(cached, parentGid, pose) : Optional.empty();
        ActionGroupFrame frame = new ActionGroupFrame(
                gid, parentGid, kind, rev, pose, prevOpt, parts, groupParams);
        cacheSingleFrame(cached, stateSig, frame);
        builder.addGroup(frame);
    }

    private Optional<RenderPose> previousPose(CachedAnimFrames cached, long parentGid, RenderPose pose) {
        if (!tickInterpEnabled || cached == null || cached.parentGid != parentGid || cached.frames.length != 1) {
            return Optional.empty();
        }
        RenderPose previous = cached.frames[0].currentPose();
        return previous.equals(pose) ? Optional.empty() : Optional.of(previous);
    }

    private void cacheSingleFrame(CachedAnimFrames cached, long stateSig, ActionGroupFrame frame) {
        if (cached == null) {
            cached = new CachedAnimFrames();
            animFramesCache.put(frame.groupId(), cached);
        }
        cached.stateSig = stateSig;
        cached.parentGid = frame.parentGroupId();
        cached.anchorPose = frame.currentPose();
        cached.hasActiveInterp = frame.previousMotionPose().isPresent();
        if (cached.frames.length != 1) {
            cached.childGids = new long[1];
            cached.frames = new ActionGroupFrame[1];
        }
        cached.childGids[0] = frame.groupId();
        cached.frames[0] = frame;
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
        if (carId == null || cells == null) return;
        List<TickTarget> targets = cells.isEmpty() ? List.of() : indexForCarriage(carId, layoutCells).tickTargets();
        updateTickTargets(carId, targets);
        if (targets.isEmpty()) return;
        RenderPose safePose = bodyPose != null ? bodyPose : RenderPose.IDENTITY;
        RainProbe safeRain = rainProbe != null ? rainProbe : RainProbe.NEVER;
        HandleLookup safeHandles = handleLookup != null ? handleLookup : HandleLookup.NEUTRAL;
        for (int i = 0; i < targets.size(); i++) {
            TickTarget target = targets.get(i);
            DynamicCellEntry entry = target.entry();
            long gid = target.groupId();
            Cell cell = entry.cell();
            BlockStateData b = cells == layoutCells ? entry.state() : cells.get(cell);
            Map<String, String> props = b.properties();
            String path = b.blockId().path();
            switch (target.action()) {
                case DOOR -> stepDoorChaser(gid, path, isDoorOpen(props, b.payloadAs(DoorCellData.class)));
                case END_FACE -> stepDoorChaser(gid, path, isObjEndFaceOpen(props, b.payloadAs(StationDeviceCellData.class)));
                case END_DOOR -> stepDoorChaser(gid, path, "true".equalsIgnoreCase(props.get("open")));
                case COUPLER -> {
                    boolean coupled = Boolean.TRUE.equals(couplerCoupledState.get(gid));
                    boolean open = "true".equalsIgnoreCase(props.get("open"));
                    boolean covered = isCoveredCoupler(defaultCouplerModelId(path));
                    stepLinearChaser(gid, open && (covered || !coupled) ? 1f : 0f, COUPLER_STEP);
                }
                case NOSE_COVER -> {
                    boolean coupled = Boolean.TRUE.equals(couplerCoupledState.get(gid));
                    boolean open = "true".equalsIgnoreCase(props.get("open"));
                    stepLinearChaser(gid, (coupled || open) ? 1f : 0f, (float) (1.0 / CouplerCoverKinematics.CRH1_DURATION_TICKS));
                }
                case FAIRING -> {
                    var front = b.payloadAs(HeadCellData.Cr200jFront.class);
                    boolean open = front.map(HeadCellData.Cr200jFront::fairingOpen).orElse(false)
                            || "true".equalsIgnoreCase(props.get("open"));
                    stepLinearChaser(gid, open ? 1f : 0f, InterCarriageVisualEmitter.CR200J_FAIRING_PER_TICK);
                    cr200jWipers.computeIfAbsent(gid, k -> new WiperAndPartKinematics.Cr200jWiperChaser())
                            .tick(front.map(HeadCellData.Cr200jFront::windShieldActive).orElse(true));
                }
                case WIPER -> ss7dWipers.computeIfAbsent(gid, k -> new WiperAndPartKinematics.Ss7dWiperController())
                        .tick(nowTick, () -> {
                            Vec probe = WiperAndPartKinematics.ss7dRainProbeLocal(entry.facing())
                                    .add(new Vec(cell.x(), cell.y(), cell.z()));
                            return safeRain.isRainingAt(safePose.transformPoint(probe));
                        });
                case HOOK -> {
                    boolean coupled = Boolean.TRUE.equals(couplerCoupledState.get(gid));
                    boolean open = !"false".equalsIgnoreCase(props.get("open")) && !coupled;
                    stepLinearChaser(gid, open ? 1f : 0f, COUPLER_STEP);
                }
                case HANDLES -> {
                    if (willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost.isOmniConsolePath(b.blockId().path())) {
                        Map<String, Integer> nextInts = safeHandles.forOmniConsole(trainId, carId, cell, b);
                        Map<String, Double> prev = currCustomHandles.get(gid);
                        if (prev == null) {
                            Map<String, Double> init = toDoubleControls(nextInts);
                            prevCustomHandles.put(gid, init);
                            currCustomHandles.put(gid, init);
                        } else {
                            prevCustomHandles.put(gid, prev);
                            currCustomHandles.put(gid, smoothCustomControls(prev, nextInts));
                        }
                    } else {
                        HandleState next = safeHandles.forConsole(trainId, carId, cell, b);
                        if (next == null) next = HandleState.NEUTRAL;
                        HandleState prev = currCabHandles.getOrDefault(gid, next);
                        prevCabHandles.put(gid, prev);
                        currCabHandles.put(gid, prev.smoothToward(next));
                    }
                }
                case WORKBENCH_DOOR -> {
                    boolean open = props.containsKey("open")
                            ? "true".equalsIgnoreCase(props.get("open"))
                            : b.payloadAs(ModelWorkbenchCellData.class).map(ModelWorkbenchCellData::doorOpen).orElse(false);
                    stepWorkbenchDoorChaser(gid, open, target.doorTicks());
                }
            }
        }
    }

    private void updateTickTargets(UUID carId, List<TickTarget> targets) {
        List<TickTarget> previous = activeTargets.get(carId);
        if (previous == targets) return;
        if (targets.isEmpty()) activeTargets.remove(carId);
        else activeTargets.put(carId, targets);
        if (previous == null) return;
        Set<Long> retained = new HashSet<>();
        for (TickTarget target : targets) retained.add(target.groupId());
        for (TickTarget old : previous) {
            if (!retained.contains(old.groupId())) evictChildState(old.groupId());
        }
    }

    /** Returns {@code true} if any chaser/wiper/cab-handle animation moved on the latest tick for {@code carId}. */
    public boolean hasActiveAnimationTick(UUID carId) {
        if (carId == null) return false;
        List<TickTarget> targets = activeTargets.get(carId);
        if (targets == null) return false;
        for (TickTarget target : targets) {
            long gid = target.groupId();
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
            Map<String, Double> currC = currCustomHandles.get(gid);
            if (currC != null && !currC.equals(prevCustomHandles.get(gid))) {
                return true;
            }
        }
        return false;
    }

    /** The signal is shared, but each visible desk can switch modes while all handles are stationary. */
    boolean cabDisplayChanged(UUID trainId, UUID carId, long gameTick, HandleLookup handles) {
        var frame = previousFrames.get(carId);
        if (frame == null || frame.cabSignal == null) return false;
        for (var desk : frame.desks) {
            if (handles.simple(carId, desk.cell(), desk.block()) != desk.shunting()) return true;
        }
        var entry = CabDmiClientState.forTrain(trainId).orElse(null);
        var code = entry == null ? CtcsProfile.Code.UNKNOWN : entry.displayState().dmi().ctcs().code();
        String selected = entry == null ? "" : entry.displayState().selectedSignalSource();
        return frame.cabSignal != code || !selected.equals(frame.selectedSignalSource)
                || frame.signalLit != Ctcs2DmiSurface.signalLit(code, gameTick);
    }

    /** Returns {@code true} if {@code carId} contains cab consoles or electronic displays that may update while parked. */
    public boolean hasLiveDisplayCandidate(UUID carId, Map<Cell, BlockStateData> cells) {
        if (carId == null || cells == null || cells.isEmpty()) return false;
        return indexForCarriage(carId, cells).hasLiveDisplayCandidate();
    }

    // ==================== Per-Frame Pure-Java API-6 Emission ====================

    /** Convenience overload that deduplicates and emits Channel B dynamic textures directly into {@code builder}. */
    public void emitCarriageDynamics(CarriageEmitContext ctx, RenderSubmission.Builder builder) {
        emitCarriageDynamics(ctx, builder, null);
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

        var textures = pendingTextures != null ? pendingTextures : new LinkedHashMap<String, DynamicTextureSpec>();
        new CarriageEmission(ctx, builder, textures, layoutCells).emit();
        if (pendingTextures == null) textures.values().forEach(builder::addDynamicTexture);
    }

    /** Per-submission data shared by all cell handlers. No per-cell dispatch objects are created. */
    private final class CarriageEmission {
        private final CarriageEmitContext ctx;
        private final RenderSubmission.Builder builder;
        private final Map<String, DynamicTextureSpec> texSink;
        private final Map<Cell, BlockStateData> layoutCells;
        private final UUID carId;
        private final String carKey;
        private final long bodyGid;
        private final RenderPose bodyPose;
        private final float partialTick;
        private final AssetAvailability assets;
        private final CarriageFrame liveChildren;
        private final CachedCarriageAttachments parsedAtt;
        private final DynamicCellIndex cellIndex;
        private final boolean mergeRigid;
        private final double carriageFloorOffset;
        private final int travelSign;

        CarriageEmission(CarriageEmitContext ctx, RenderSubmission.Builder builder,
                Map<String, DynamicTextureSpec> texSink, Map<Cell, BlockStateData> layoutCells) {
            this.ctx = ctx;
            this.builder = builder;
            this.texSink = texSink;
            this.layoutCells = layoutCells;
            carId = ctx.carriageId();
            carKey = shortId(carId);
            bodyGid = ctx.bodyGroupId();
            bodyPose = ctx.bodyPose();
            partialTick = ctx.partialTick();
            assets = ctx.assets();
            mergeRigid = bodyGid != ActionGroupFrame.ROOT_PARENT;
            liveChildren = spareFrame == null ? new CarriageFrame() : spareFrame;
            spareFrame = null;
            HandleState handles = ctx.handleLookup().forTrain(ctx.trainId());
            int reverser = handles == null ? 0 : handles.reverser();
            travelSign = Math.abs(ctx.speedMps()) > 0.05
                    ? (ctx.speedMps() >= 0.0 ? 1 : -1) : (reverser != 0 ? reverser : 1);
            parsedAtt = resolveCachedAttachments(carId, ctx.attachments());
            cellIndex = indexForCarriage(carId, layoutCells);
            carriageFloorOffset = parsedAtt.floorOffset(cellIndex);
        }

        void emit() {
            var decals = parsedAtt.carDecals;
            for (int i = 0; i < decals.size(); i++) {
                String hash = decals.get(i).decal().imageHash();
                queueTexture("decal:" + hash, hash, assets, texSink);
            }

            List<DynamicCellEntry> cells = prepareAttachments();
            for (int i = 0; i < cells.size(); i++) emitCell(cells.get(i));
            if (parsedAtt.projected != null) emitProjected(parsedAtt.projected);
            if (!mergeRigid) {
                for (var entry : parsedAtt.signageAttachments) {
                    var sign = (SignageAttachmentPayload) entry.data().payload();
                    emitSignageAttachment(carKey, bodyGid, entry.anchorCell(), entry.data().attachmentId(),
                            sign, liveChildren.surfaces, builder);
                }
            }
            emitCachedBodyOpenings(parsedAtt, bodyGid, assets, builder);
            retirePreviousFrame();
        }

        private void emitProjected(DecalBatch batch) {
            for (String hash : batch.hashes()) queueTexture("decal:" + hash, hash, assets, texSink);
            long generation = assets.assetGeneration();
            DecalBatch.Frames frames = (cell, sink) -> {
                var state = layoutCells.get(cell);
                if (state != null) visitMovingParts(carId, cell, state, true, sink);
            };
            if (batch.updateStateParts(ctx.cells()::get, assets::windowPose) || batch.needsBuild(bodyGid, generation, frames)) {
                batch.build(carId.toString(), bodyGid, new Cell(0, 0, 0), frames, generation,
                        assets::hasDecalTexture, new DecalWindows(parsedAtt.carWindows, imageCuts));
            }
            var draws = batch.draws();
            for (int i = 0; i < draws.size(); i++) {
                var draw = draws.get(i);
                liveChildren.add(draw.frame().groupId());
                builder.addProceduralMesh(draw.mesh());
                builder.addGroup(draw.frame());
            }
        }

        private void retirePreviousFrame() {
            CarriageFrame previous = previousFrames.put(carId, liveChildren);
            if (previous == null) return;
            if (!previous.sameGroups(liveChildren)) {
                for (long oldGid : previous.removedGroups(liveChildren)) {
                    builder.removeGroup(oldGid);
                    evictChildState(oldGid);
                }
            }
            if (!previous.surfaces.equals(liveChildren.surfaces)) {
                var removed = new HashSet<>(previous.surfaces);
                removed.removeAll(liveChildren.surfaces);
                removed.forEach(surfaceStates::remove);
            }
            previous.clear();
            spareFrame = previous;
        }

        private List<DynamicCellEntry> prepareAttachments() {
            emitCargo("table:meals", RenderPose.IDENTITY,
                    meals.computeIfAbsent(carId, id -> new MealEmitter()).submit(ctx.cells(), builder));
            if (!mergeRigid) {
                staticSignageByCarriage.remove(carId);
                for (BogeyAttachmentPayload bp : parsedAtt.attachedBogeys) {
                    emitBogeyTop(carId, bodyGid, bp.anchorCell(), cellKey(bp.anchorCell()),
                            BogeyTop.attached(bp), liveChildren, builder);
                }
                return cellIndex.dynamicCells();
            }
            // Running carriages merge static parts into the body. Stickered paint keeps its own cut group.
            CachedCarriageRigidBundle rigid = resolveOrBuildRigidBundle(
                    carId, bodyGid, cellIndex, parsedAtt, assets, builder);
            rigid.queueTextures(assets, texSink, tickInterpEnabled);
            if (rigid.cargo != null) {
                emitCargo("rack:cargo", RenderPose.IDENTITY, rigid.cargo.carriage(ctx.cells(), assets, builder));
            }
            emitCargo("suitcase:floor", RenderPose.IDENTITY, rigid.floorSuitcases.carriage(ctx.cells()));
            if (rigid.stickeredPaintFrame != null) {
                liveChildren.add(rigid.stickeredPaintGid);
                builder.addGroup(rigid.stickeredPaintFrame);
                List<OpeningCutoutSubmission> spOps = rigid.stickeredPaintOpenings;
                for (int oi = 0, on = spOps.size(); oi < on; oi++) {
                    builder.addOpening(spOps.get(oi));
                }
            }
            CachedCarriageStaticSignage staticSign = resolveOrBuildStaticSignage(
                    carId, carKey, bodyGid, layoutCells, ctx.attachments(), cellIndex,
                    parsedAtt.signageAttachments, ctx.triangleSource());
            List<VectorTextSurface> staticSurfs = staticSign.surfaces;
            for (int si = 0, sn = staticSurfs.size(); si < sn; si++) {
                builder.addVectorTextSurface(staticSurfs.get(si));
            }
            List<String> staticKeys = staticSign.surfaceKeys;
            for (int ki = 0, kn = staticKeys.size(); ki < kn; ki++) {
                liveChildren.surfaces.add(staticKeys.get(ki));
            }
            return rigid.nonRigidCells;
        }

        private void emitCell(DynamicCellEntry entry) {
            if (entry.arm() != null) {
                if (mergeRigid) emitCatalogArm(entry);
                return;
            }
            Cell cell = entry.cell();
            BlockStateData b = ctx.cells() == layoutCells ? entry.state() : ctx.cells().get(cell);
            String path = b.blockId().path();
            if (isStandaloneBogeyBlock(b)) {
                emitBogeyTop(carId, bodyGid, cell, entry.cellKey(), BogeyTop.standalone(b), liveChildren, builder);
            } else if (isBlockStateDoor(path)) {
                emitStateDoor(entry, b);
            } else if (isCustomRenderedDoorPath(path)) {
                emitPassengerDoor(entry, b);
            } else if (isObjEndFacePath(path)) {
                emitEndFaceDoor(entry, b);
            } else if (isStandaloneCouplerPath(path)) {
                emitCoupler(entry, b);
            } else if (EndFaceDeformEmitter.isSupportedEndFace(path)) {
                emitGangway(entry, b);
            } else if ("crh1a_head".equals(path)) {
                emitCrh1Head(entry, b);
            } else if ("cr200j_front".equals(path)) {
                emitCr200Front(entry, b);
            } else if (isPaint(path)) {
                emitPaint(entry, b);
            } else if (isFreePlaceBlock(b)) {
                emitFreePlace(entry, b);
            } else if ("suitcase".equals(path)) {
                emitSuitcase(entry, b);
            } else if ("model_workbench".equals(path)) {
                emitWorkbench(entry, b);
            } else if ("ss7d_head".equals(path)) {
                emitSs7dHead(entry, b);
            } else if (willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.isConsoleBlockPath(path)) {
                emitConsole(entry, b);
            } else {
                emitLivePisSignageOnly(carKey, bodyGid, cell, b, path, entry.facing(), b.properties(),
                        ctx, liveChildren.surfaces, builder);
                if (!mergeRigid) emitFixedSignage(carKey, bodyGid, cell, b, entry.facing(),
                        ctx.triangleSource(), liveChildren.surfaces, builder);
            }
        }

        private ActionGroupFrame.GroupKind attachmentKind() {
            return mergeRigid ? ActionGroupFrame.GroupKind.ATTACHMENT : ActionGroupFrame.GroupKind.STATIC_WORLD;
        }

        private CoupledPartner partner(long gid, DynamicCellEntry entry) {
            return mergeRigid ? partners.resolve(gid, entry, ctx) : null;
        }

        private double armYaw(long gid, Vec pivot, double restYaw, CoupledPartner partner) {
            double yaw = restYaw;
            if (partner != null) {
                Vec direction = partner.partnerContactInMyBody().subtract(pivot);
                if (Math.hypot(direction.x(), direction.z()) > 1e-6) yaw = Math.atan2(-direction.x(), -direction.z());
            }
            return smoothCouplerYaw(gid, yaw, partner != null);
        }

        private void emitCatalogArm(DynamicCellEntry dce) {
            var arm = dce.arm();
            long gid = ActionGroupId.forCoupler(carId, dce.cellKey());
            var partner = partners.resolve(gid, dce, ctx);
            couplerCoupledState.put(gid, partner != null);
            Vec pivot = rotatedBlockPoint(dce.cell(), dce.facing(), arm.pivot());
            double yaw = armYaw(gid, pivot, facingYawRadians(dce.facing()), partner);
            var pose = RenderPose.rigid(pivot, Quat.rotationY(yaw));
            emitPoseAnimatedPartsCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.COUPLER, pose,
                    System.identityHashCode(arm), arm::parts, InstanceParams.DEFAULT, liveChildren);
        }

        private void emitStateDoor(DynamicCellEntry entry, BlockStateData b) {
            Cell cell = entry.cell();
            String cKey = entry.cellKey();
            Map<String, String> props = b.properties();
            long gid = ActionGroupId.forMovingPart(carId, "door:" + cKey);
            long signature = 31L * b.blockId().hashCode() + props.hashCode();
            emitRigidMovingGroupCached(builder, gid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                    RenderPose.translated(cell.x(), cell.y(), cell.z()), signature, signature,
                    () -> List.of(ModelPartRef.of(CarriageRenderEmitter.blockStateGeometryId(b), "solid")),
                    InstanceParams.DEFAULT, liveChildren);
        }

        private void emitPassengerDoor(DynamicCellEntry entry, BlockStateData b) {
            Cell cell = entry.cell();
            String cKey = entry.cellKey();
            Face facing = entry.facing();
            String path = b.blockId().path();
            Map<String, String> props = b.properties();
            if ("upper".equalsIgnoreCase(props.get("half"))) return;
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
                            attachmentKind(),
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
        }

        private void emitEndFaceDoor(DynamicCellEntry entry, BlockStateData b) {
            Cell cell = entry.cell();
            String cKey = entry.cellKey();
            Face facing = entry.facing();
            String path = b.blockId().path();
            Map<String, String> props = b.properties();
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
        }

        private void emitCoupler(DynamicCellEntry entry, BlockStateData b) {
            Cell cell = entry.cell();
            String cKey = entry.cellKey();
            Face facing = entry.facing();
            String path = b.blockId().path();
            Map<String, String> props = b.properties();
            long gid = ActionGroupId.forCoupler(carId, cKey);
            liveChildren.add(gid);
            boolean open = "true".equalsIgnoreCase(props.get("open"));
            String modelId = defaultCouplerModelId(path);
            boolean isCovered = isCoveredCoupler(modelId);
            Optional<CouplerCellData> couplerData = b.payloadAs(CouplerCellData.class);
            CouplerCellData.AdapterRecord adapter = couplerData.flatMap(CouplerCellData::adapter).orElse(null);
            CoupledPartner cp = partner(gid, entry);
            couplerCoupledState.put(gid, cp != null);
            float targetProg = isCovered ? (open ? 1.0f : 0.0f) : (cp != null ? 0.0f : (open ? 1.0f : 0.0f));
            float prog = sampleChaser(gid, targetProg, partialTick);
            float adapterKnuckle = cp != null
                    ? 0.0f
                    : couplerData.flatMap(CouplerCellData::rescueKnuckle)
                            .map(rk -> rk.progress(ctx.gameTimeTicks(), partialTick))
                            .orElse(adapter != null ? 1.0f : prog);

            if (!mergeRigid) {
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
                double smoothYaw = armYaw(gid, pivot, restYaw, cp);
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
        }

        private void emitGangway(DynamicCellEntry entry, BlockStateData b) {
            Cell cell = entry.cell();
            String cKey = entry.cellKey();
            Face facing = entry.facing();
            String path = b.blockId().path();
            Map<String, String> props = b.properties();
            // Both mounts must follow the same presented bodies as the visible end faces.
            long armGid = ActionGroupId.forCoupler(carId, "ef_arm:" + cKey);
            CoupledPartner cp = partner(armGid, entry);
            BellowsDeformation.PartnerMount partnerInBlockFrame = cp != null ? cp.partnerBlockLocalMount() : null;
            boolean doorOpen = "true".equalsIgnoreCase(props.get("open"));
            long doorChaserId = EndFaceDeformEmitter.endFaceGroupId(carId, "ef_door:" + cKey);
            float doorProg = EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)
                    ? sampleChaser(doorChaserId, doorOpen ? 1.0f : 0.0f, partialTick)
                    : 0.0f;
            String variant = props.getOrDefault("variant", "original");
            int firstGroup = builder.groups().size();
            EndFaceDeformEmitter.emitCarriageEndFace(
                    builder, ctx.triangleSource(), carId, bodyGid, cell, path, facing, variant, doorProg,
                    partnerInBlockFrame,
                    cp != null ? cp.partnerCarId() : null,
                    cp != null ? cp.partnerPath() : null,
                    cp != null ? cp.partnerVariant() : null,
                    null, CarriageDynamicVisualEmitter.this::nextRev, false);
            for (int i = firstGroup; i < builder.groups().size(); i++) {
                liveChildren.add(builder.groups().get(i).groupId());
            }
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
            if (mergeRigid) {
                liveChildren.add(armGid);
                CouplerCellData.AdapterRecord adapter = couplerData.flatMap(CouplerCellData::adapter).orElse(null);
                float adapterKnuckle = cp != null
                        ? 0.0f
                        : couplerData.flatMap(CouplerCellData::rescueKnuckle)
                                .map(rk -> rk.progress(ctx.gameTimeTicks(), partialTick))
                                .orElse(1.0f);
                Vec pivot = rotatedBlockPoint(cell, facing, CouplerRenderEmitter.armPivotForBlock(path))
                        .add(new Vec(0.0, -carriageFloorOffset, 0.0));
                double smoothYaw = armYaw(armGid, pivot, facingYawRadians(facing), cp);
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

            if (!mergeRigid && EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)) {
                emitFixedSignage(carKey, bodyGid, cell, b, facing, ctx.triangleSource(), liveChildren.surfaces, builder);
            }
        }

        private void emitCrh1Head(DynamicCellEntry entry, BlockStateData b) {
            Cell cell = entry.cell();
            String cKey = entry.cellKey();
            Face facing = entry.facing();
            String path = b.blockId().path();
            Map<String, String> props = b.properties();
            long gid = ActionGroupId.forMovingPart(carId, "crh1head:" + cKey);
            liveChildren.add(gid);
            CoupledPartner cp = partner(gid, entry);
            couplerCoupledState.put(gid, cp != null);
            boolean open = "true".equalsIgnoreCase(props.get("open")) || cp != null;
            Optional<HeadCellData.Crh1Head> crh1Opt = b.payloadAs(HeadCellData.Crh1Head.class);
            double nowTicks = ctx.gameTimeTicks() + (double) partialTick;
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
                    .add(new Vec(0.0, mergeRigid ? -carriageFloorOffset : 0.0, 0.0));
            if (!mergeRigid) {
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
                double smoothYaw = armYaw(armGid, pivot, facingYawRadians(facing), cp);
                long armSig = (Float.floatToIntBits(prog) * 31L) ^ Double.doubleToLongBits(smoothYaw);
                emitPoseAnimatedPartsCached(builder, armGid, bodyGid, ActionGroupFrame.GroupKind.COUPLER,
                        RenderPose.rigid(pivot, Quat.rotationY(smoothYaw)),
                        armSig, () -> CouplerRenderEmitter.emitMovingArm("crh1a_head", prog, "", 0.0f),
                        InstanceParams.DEFAULT, liveChildren);
            }
        }

        private void emitCr200Front(DynamicCellEntry entry, BlockStateData b) {
            Cell cell = entry.cell();
            String cKey = entry.cellKey();
            Face facing = entry.facing();
            Map<String, String> props = b.properties();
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
        }

        private void emitSs7dHead(DynamicCellEntry entry, BlockStateData b) {
            Cell cell = entry.cell();
            String cKey = entry.cellKey();
            Face facing = entry.facing();
            String path = b.blockId().path();
            Map<String, String> props = b.properties();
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
                        attachmentKind(),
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
            CoupledPartner cp = partner(hookGid, entry);
            couplerCoupledState.put(hookGid, cp != null);
            boolean openKnuckle = !"false".equalsIgnoreCase(props.get("open")) && cp == null;
            float knuckleProg = sampleChaser(hookGid, openKnuckle ? 1.0f : 0.0f, partialTick);
            Vec pivot = rotatedBlockPoint(cell, facing, CouplerRenderEmitter.SS7D_HEAD_ARM_ORIGIN)
                    .add(new Vec(0.0, mergeRigid ? -carriageFloorOffset : 0.0, 0.0));
            if (!mergeRigid) {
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
                double smoothYaw = armYaw(hookGid, pivot, facingYawRadians(facing), cp);
                long hookSig = (Float.floatToIntBits(knuckleProg) * 31L) ^ Double.doubleToLongBits(smoothYaw);
                emitPoseAnimatedPartsCached(builder, hookGid, bodyGid, ActionGroupFrame.GroupKind.COUPLER,
                        RenderPose.rigid(pivot, Quat.rotationY(smoothYaw)),
                        hookSig, () -> CouplerRenderEmitter.emitMovingArm("ss7d_head", knuckleProg, "", 0.0f),
                        InstanceParams.DEFAULT, liveChildren);
            }

            if (!mergeRigid) {
                emitFixedSignage(carKey, bodyGid, cell, b, facing, ctx.triangleSource(), liveChildren.surfaces, builder);
            }
        }

        private void emitConsole(DynamicCellEntry entry, BlockStateData b) {
            Cell cell = entry.cell();
            String cKey = entry.cellKey();
            Face facing = entry.facing();
            String path = b.blockId().path();
            if (willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost.isOmniConsolePath(path)) {
                emitOmniConsole(entry, b);
                return;
            }
            ConsoleKind kind = ConsoleKind.fromBlockPath(path);
            if (kind == ConsoleKind.CRH2A_STANDARD) return;
            if (!mergeRigid) {
                List<ModelPartRef> staticParts = DrivingConsoleVisualEmitter.emitConsoleStaticParts(kind, facing);
                if (!staticParts.isEmpty()) {
                    long staticGid = ActionGroupId.forMovingPart(carId, "cab_static:" + cKey);
                    liveChildren.add(staticGid);
                    long sRev = nextRev(staticGid, Objects.hash("cab_static", kind.ordinal(), facing.ordinal()));
                    builder.addGroup(new ActionGroupFrame(
                            staticGid, bodyGid,
                            attachmentKind(),
                            sRev, RenderPose.translated(cell.x(), cell.y(), cell.z()),
                            Optional.empty(), staticParts, InstanceParams.DEFAULT));
                }
            }
            long gid = ActionGroupId.forMovingPart(carId, "cab:" + cKey);
            liveChildren.add(gid);
            HandleState rawHs = ctx.handleLookup().forConsole(ctx.trainId(), carId, cell, b);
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
                Optional<CabDmiClientState.Entry> dmiOpt = ctx.dmiLookup().apply(ctx.trainId());
                double liveSpeedKmh = Math.round(Math.abs(ctx.speedMps()) * 3.6 * 2.0) * 0.5;
                CabDisplayState display;
                boolean shunting = ctx.handleLookup().simple(carId, cell, b);
                if (!mergeRigid) {
                    display = DrivingConsoleVisualEmitter.staticBenchDisplayState(
                            currHs.automatic(), shunting, currHs.power(), currHs.brake());
                } else {
                    display = dmiOpt.map(CabDmiClientState.Entry::displayState)
                            .orElseGet(() -> CabDisplayState.speedOnly(liveSpeedKmh))
                            .forDesk(liveSpeedKmh, currHs.automatic(), shunting);
                }
                int planRange = dmiOpt.map(CabDmiClientState.Entry::planningRangeM)
                        .orElse(Ctcs2DmiSurface.RANGE_16KM);
                String surfaceId = "cdmi_" + carKey + "_" + cellUnderscoreKey(cell);
                DmiState dmi = display.dmi();
                // Include only the visible phase, so a stopped train can flash without invalidating steady lamps.
                long gameTick = ctx.gameTimeTicks();
                boolean signalLit = Ctcs2DmiSurface.signalLit(dmi.ctcs().code(), gameTick);
                if (mergeRigid) {
                    liveChildren.desks.add(new VisibleDesk(cell, b, shunting));
                    liveChildren.cabSignal = dmi.ctcs().code();
                    liveChildren.selectedSignalSource = display.selectedSignalSource();
                    liveChildren.signalLit = signalLit;
                }
                long dmiRev = nextSurfaceRev(surfaceId, bodyGid, Objects.hash(
                        tickHandleSig, Math.round(display.speedKmh() * 2.0), dmi.mode().ordinal(),
                        dmi.target(), Math.round(dmi.lineLimitKmh() * 10.0),
                        Math.round(dmi.brake() * 100.0), dmi.time(), dmi.kilometerMarker(),
                        dmi.trainNumber(), dmi.stationName(), dmi.compatibilityStatus(),
                        dmi.ctcs().code().ordinal(), display.selectedSignalSource(), signalLit, dmi.ctcs().targets().hashCode(),
                        dmi.speedReadings(), planRange), liveChildren.surfaces);
                final CabDisplayState finalDisplay = display;
                emitCachedSurface(builder, surfaceId, () ->
                        DrivingConsoleVisualEmitter.emitConsoleDmiSurface(
                                surfaceId, bodyGid, dmiRev, cell, facing, kind, finalDisplay, planRange, gameTick));
            }
        }

        private void emitOmniConsole(DynamicCellEntry entry, BlockStateData b) {
            Cell cell = entry.cell();
            String cKey = entry.cellKey();
            Face facing = entry.facing();
            OmniConsoleCellData payload = b.payloadAs(OmniConsoleCellData.class)
                    .orElse(OmniConsoleCellData.EMPTY);
            OmniConsoleConfig cfg;
            try {
                cfg = OmniConsoleBinaryCodec.decode(payload.configBytes());
            } catch (Exception e) {
                cfg = OmniConsoleConfig.DEFAULT;
            }
            long tickGid = ActionGroupId.forMovingPart(carId, "cab:" + cKey);
            Map<String, Integer> liveVals = ctx.handleLookup().forOmniConsole(ctx.trainId(), carId, cell, b);
            Map<String, Integer> ctrlValues = (liveVals != null && !liveVals.isEmpty())
                    ? liveVals
                    : payload.cabState().controlValues();
            Map<String, Double> prevSmooth = prevCustomHandles.get(tickGid);
            Map<String, Double> currSmooth = currCustomHandles.get(tickGid);
            Map<String, Double> smoothVals = (prevSmooth != null && currSmooth != null)
                    ? lerpCustomControls(prevSmooth, currSmooth, partialTick)
                    : toDoubleControls(ctrlValues);

            // Publish built-in cutout desk texture or custom workbench textures if needed
            if (cfg.hasCustomModel() && cfg.customDesk() != null) {
                for (String texHash : cfg.customDesk().textureHashes()) {
                    if (texHash != null && !texHash.isEmpty() && ctx.assets().hasWorkbenchTexture(texHash)) {
                        queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(texHash, false), texHash, assets, texSink);
                        queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(texHash, true), texHash, assets, texSink);
                    }
                }
            } else if (cfg.hasDmi()) {
                OmniConsoleCatalog.DeskStyleDef style = OmniConsoleCatalog.deskStyle(cfg.deskStyleId());
                if (!style.paintTextureId().isEmpty()) {
                    DynamicTextureSpec builtinTex = ctx.assets().builtinDefaultTextures().get(style.paintTextureId());
                    if (builtinTex != null) {
                        if (texSink != null) texSink.putIfAbsent(style.paintTextureId(), builtinTex);
                        else builder.addDynamicTexture(builtinTex);
                    }
                }
            }

            long deskGid = ActionGroupId.forMovingPart(carId, "cc_desk:" + cKey);
            long ctrlGid = ActionGroupId.forMovingPart(carId, "cc_ctrl:" + cKey);
            liveChildren.add(deskGid);
            liveChildren.add(ctrlGid);

            int cfgHash = Arrays.hashCode(payload.configBytes());
            long deskSig = Objects.hash(cfgHash, facing.ordinal(), ctx.assets().assetGeneration());
            long ctrlSig = Objects.hash(cfgHash, facing.ordinal(), hashSmoothControls(smoothVals));
            long deskRev = nextRev(deskGid, deskSig);
            long ctrlRev = nextRev(ctrlGid, ctrlSig);

            CabDisplayState display = DrivingConsoleVisualEmitter.staticBenchDisplayState(
                    payload.cabState().automatic(), payload.cabState().simple(),
                    payload.cabState().power(), payload.cabState().brake());
            int planRange = Ctcs2DmiSurface.RANGE_16KM;
            if (mergeRigid) {
                Optional<CabDmiClientState.Entry> dmiOpt = ctx.dmiLookup().apply(ctx.trainId());
                double liveSpeedKmh = Math.round(Math.abs(ctx.speedMps()) * 3.6 * 2.0) * 0.5;
                display = dmiOpt.map(CabDmiClientState.Entry::displayState)
                        .orElseGet(() -> CabDisplayState.speedOnly(liveSpeedKmh))
                        .forDesk(liveSpeedKmh, payload.cabState().automatic(), payload.cabState().simple());
                planRange = dmiOpt.map(CabDmiClientState.Entry::planningRangeM).orElse(Ctcs2DmiSurface.RANGE_16KM);
            }

            OmniConsoleVisualEmitter.emitIntoSmooth(
                    builder, deskGid, ctrlGid, bodyGid,
                    attachmentKind(),
                    deskRev, ctrlRev, cell, facing, cfg, smoothVals,
                    ctx.assets()::meshForHash,
                    display, planRange, ctx.gameTimeTicks(),
                    "omnidmi_" + carKey + "_" + cellUnderscoreKey(cell),
                    !cfg.hasCustomModel());
        }

        private void emitCargo(String key, RenderPose pose, List<ModelPartRef> parts) {
            if (parts.isEmpty()) return;
            long id = ActionGroupId.forMovingPart(carId, key);
            liveChildren.add(id);
            builder.addGroup(new ActionGroupFrame(id, bodyGid, attachmentKind(), nextRev(id, parts.hashCode()),
                    pose, Optional.empty(), parts, InstanceParams.DEFAULT));
        }

        private void emitSuitcase(DynamicCellEntry entry, BlockStateData b) {
            Cell cell = entry.cell();
            String cKey = entry.cellKey();
            long gid = ActionGroupId.forMovingPart(carId, "sc:" + cKey);
            liveChildren.add(gid);
            willow.train.hexie.base.space.payload.SuitcaseCellData data =
                    b.payloadAs(willow.train.hexie.base.space.payload.SuitcaseCellData.class)
                            .orElse(willow.train.hexie.base.space.payload.SuitcaseCellData.DEFAULT);
            ModelPartRef part = SuitcaseVisualEmitter.standingPart(cell, data);
            long rev = nextRev(gid, Objects.hash(data.styleId(), data.yawDeg(), data.offsetX(), data.offsetZ()));
            builder.addGroup(new ActionGroupFrame(
                    gid, bodyGid, attachmentKind(), rev,
                    RenderPose.IDENTITY, Optional.empty(), List.of(part), InstanceParams.DEFAULT));
        }

        private void emitFreePlace(DynamicCellEntry entry, BlockStateData b) {
            Cell cell = entry.cell();
            String cKey = entry.cellKey();
            if (b.blockId().equals(FreePlaceModel.LUGGAGE_RACK.blockId())
                    && b.payload().orElse(null) instanceof FreePlaceCellData data && data.hasCargo()) {
                var cargo = RackCargoEmitter.world(data, assets, builder);
                emitCargo("rack:cargo:" + cKey, CustomSceneEmitter.computeFreePlacePose(cell, resolveFreePlaceConfig(b)), cargo);
            }
            long gid = ActionGroupId.forMovingPart(carId, "fpl:" + cKey);
            liveChildren.add(gid);
            CachedStaticAttachment cached = staticAttachmentCache.get(gid);
            if (cached != null && cached.srcState == b && cached.bodyGid == bodyGid && cached.frame != null) {
                builder.addGroup(cached.frame);
                return;
            }
            FreePlaceConfig cfg = resolveFreePlaceConfig(b);
            String geometry = freePlaceGeometry(cfg, builder, assets);
            String shape = cfg.model() == FreePlaceModel.LUGGAGE_RACK ? geometry : cfg.modelId();
            long rev = nextRev(gid, Objects.hash(shape, cfg.yaw(), cfg.pitch(), cfg.roll(),
                    cfg.offsetX(), cfg.offsetY(), cfg.offsetZ()));
            ActionGroupFrame.GroupKind fplKind = attachmentKind();
            ActionGroupFrame frame = CustomSceneEmitter.buildFreePlaceFrame(
                    gid, bodyGid, fplKind, rev, cell, cfg,
                    geometry, InstanceParams.DEFAULT);
            if (cached == null) {
                cached = new CachedStaticAttachment();
                staticAttachmentCache.put(gid, cached);
            }
            cached.srcState = b;
            cached.bodyGid = bodyGid;
            cached.frame = frame;
            builder.addGroup(frame);
        }

        private void emitPaint(DynamicCellEntry entry, BlockStateData state) {
            String path = state.blockId().path();
            boolean roof = "free_paint_roof".equals(path);
            boolean omni = "free_paint_omni".equals(path);
            long gid = ActionGroupId.forMovingPart(carId, (roof ? "fpr:" : omni ? "fpo:" : "fpp:") + entry.cellKey());
            liveChildren.add(gid);
            Cell cell = entry.cell();
            long stickers = emitCellLocalCarriageStickers(builder, gid, cell, parsedAtt.carWindows, parsedAtt.carDecals);
            long generation = assets.assetGeneration();
            queueBuiltinDefaultTextures(assets, texSink, roof, omni);
            CachedStaticAttachment cached = staticAttachmentCache.get(gid);
            if (cached == null || cached.srcState != state || cached.bodyGid != bodyGid
                    || cached.assetGen != generation || cached.stickSig != stickers || cached.frame == null) {
                PaintModelCache.Key key = paintKey(state, entry.facing());
                PaintModelCache.Model model = key.describe(assets::hasTexture);
                String id = model.geometryId();
                if (emittedSharedProceduralGeomIds.add(id) && !assets.hasCompiledGeometry(id, 1L)) {
                    builder.addProceduralMesh(key.build(id, 1L, assets::hasTexture));
                }
                if (cached == null) {
                    cached = new CachedStaticAttachment();
                    staticAttachmentCache.put(gid, cached);
                }
                cached.srcState = state;
                cached.bodyGid = bodyGid;
                cached.assetGen = generation;
                cached.stickSig = stickers;
                cached.texHashes = model.hashes();
                cached.frame = new ActionGroupFrame(gid, bodyGid, attachmentKind(),
                        nextRev(gid, model.signature() ^ (stickers * 131L)),
                        RenderPose.translated(cell.x(), cell.y(), cell.z()), Optional.empty(),
                        List.of(ModelPartRef.of(id, model.material())), InstanceParams.DEFAULT);
            }
            for (int i = 0; i < cached.texHashes.size(); i++) {
                String hash = cached.texHashes.get(i);
                queueTexture("paint:" + hash, hash, assets, texSink);
            }
            builder.addGroup(cached.frame);
        }

        private CachedStaticAttachment workbenchData(long group, BlockStateData state) {
            long generation = assets.assetGeneration();
            var cached = staticAttachmentCache.get(group);
            if (cached != null && cached.srcState == state && cached.wbCfg != null
                    && (cached.assetGen == generation || cached.wbAssets.complete)) return cached;

            var cfg = state.payloadAs(ModelWorkbenchCellData.class)
                    .map(WorkbenchModels::fromCellData).orElse(WorkbenchModels.SceneConfig.EMPTY);
            cached = new CachedStaticAttachment();
            cached.srcState = state;
            cached.assetGen = generation;
            cached.wbCfg = cfg;
            cached.wbAssets = new WorkbenchAssets(cfg, assets, false);
            cached.doors = cfg.doorTiming();
            cached.hasCouplerNode = hasTopLevelCouplerRoot(cfg);
            cached.hasDirLamp = CustomSceneEmitter.hasAnyDirectionalLampNode(cfg);
            staticAttachmentCache.put(group, cached);
            return cached;
        }

        private void emitWorkbench(DynamicCellEntry entry, BlockStateData state) {
            Cell cell = entry.cell();
            long group = ActionGroupId.forMovingPart(carId, "wb:" + entry.cellKey());
            var cached = workbenchData(group, state);
            WorkbenchAssets wb = cached.wbAssets;
            for (int i = 0; i < wb.textureHashes.size(); i++) {
                String hash = wb.textureHashes.get(i);
                queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(hash, false), hash, assets, texSink);
                queueTexture(CustomSceneEmitter.workbenchSmoothTextureId(hash, true), hash, assets, texSink);
            }
            var props = state.properties();
            boolean leading = !mergeRigid || isWorkbenchCellLeading(
                    cell, entry.facing(), travelSign, bodyPose.rotation(), ctx.worldVelocity());
            boolean hasCoupler = mergeRigid && cached.hasCouplerNode;
            int leadBit = mergeRigid && cached.hasDirLamp ? (leading ? 1 : 2) : 0;
            if (!cached.doors.hasDoors() && !hasCoupler) {
                emitFixedWorkbench(group, cell, cached, leading, leadBit);
                return;
            }

            boolean open = props.containsKey("open") ? Boolean.parseBoolean(props.get("open"))
                    : state.payloadAs(ModelWorkbenchCellData.class).map(ModelWorkbenchCellData::doorOpen).orElse(false);
            float progress = cached.doors.hasDoors() ? sampleChaser(group, open ? 1.0f : 0.0f, partialTick) : 0.0f;
            if (cached.doors.hasNestedDoors()) {
                emitNestedWorkbench(group, cell, cached, leading, leadBit, progress);
                return;
            }

            var cfg = cached.wbCfg;
            // On a moving carriage, non-directional static roots are already in the rigid bundle.
            if ((!mergeRigid || cached.hasDirLamp) && hasVisibleStaticRoots(cfg, !mergeRigid)) {
                emitStaticRoots(entry, cached, leading, leadBit);
            }
            var roots = cfg.roots();
            for (int i = 0; i < roots.size(); i++) {
                var root = roots.get(i);
                if (root == null || !root.visible()) continue;
                if (root.nodeType() == WorkbenchModels.NodeType.DOOR) {
                    emitWorkbenchDoor(entry, root, wb, leading, leadBit, progress);
                } else if (hasCoupler && root.nodeType() == WorkbenchModels.NodeType.COUPLER) {
                    emitWorkbenchCoupler(entry, root, wb, leading, leadBit);
                }
            }
        }

        private void emitFixedWorkbench(long group, Cell cell, CachedStaticAttachment cached,
                boolean leading, int leadBit) {
            liveChildren.add(group);
            if (cached.bodyGid != bodyGid || cached.frame == null || (leadBit != 0 && cached.lastLeading != leading)) {
                var cfg = cached.wbCfg;
                var wb = cached.wbAssets;
                long sig = cfg.renderSignature();
                var parts = workbenchParts(builder, assets, wb, "cfg", sig, null, false,
                        RenderPose.IDENTITY, mergeRigid, leading, (id, lookup) ->
                        CustomSceneEmitter.buildWorkbenchSplitMeshes(id, 1L, cfg, 0.0f, lookup, wb::hasTexture));
                cached.bodyGid = bodyGid;
                cached.lastLeading = leading;
                cached.frame = new ActionGroupFrame(group, bodyGid, attachmentKind(),
                        nextRev(group, (sig * 31L + wb.readyMask) * 7L + leadBit),
                        RenderPose.translated(cell.x(), cell.y(), cell.z()), Optional.empty(), parts, InstanceParams.DEFAULT);
            }
            builder.addGroup(cached.frame);
        }

        private void emitStaticRoots(DynamicCellEntry entry, CachedStaticAttachment cached,
                boolean leading, int leadBit) {
            long group = ActionGroupId.forMovingPart(carId, "wb_static:" + entry.cellKey());
            liveChildren.add(group);
            var cfg = cached.wbCfg;
            var wb = cached.wbAssets;
            long sig = workbenchStaticSignature(cfg, !mergeRigid);
            long stateSig = (sig * 31L + wb.readyMask) * 7L + leadBit;
            var frames = animFramesCache.get(group);
            if (frames != null && frames.matchesSingle(bodyGid, stateSig)) {
                builder.addGroup(frames.frames[0]);
                return;
            }
            var parts = workbenchParts(builder, assets, wb, "st", sig, null, !mergeRigid,
                    RenderPose.IDENTITY, mergeRigid, leading, (id, lookup) ->
                    CustomSceneEmitter.buildWorkbenchStaticSplitMeshes(
                            id, 1L, cfg, true, false, !mergeRigid, 0.5, 0, 0.5, lookup, wb::hasTexture));
            Cell cell = entry.cell();
            var frame = new ActionGroupFrame(group, bodyGid, attachmentKind(), nextRev(group, stateSig),
                    RenderPose.translated(cell.x(), cell.y(), cell.z()), Optional.empty(), parts, InstanceParams.DEFAULT);
            cacheSingleFrame(frames, stateSig, frame);
            builder.addGroup(frame);
        }

        private void emitWorkbenchDoor(DynamicCellEntry entry, WorkbenchModels.Node root, WorkbenchAssets wb,
                boolean leading, int leadBit, float progress) {
            long group = ActionGroupId.forMovingPart(carId, "wb_door:" + entry.cellKey() + ":" + root.id());
            liveChildren.add(group);
            long sig = root.renderSignature();
            long geometry = sig * 31L + wb.readyMask;
            long stateSig = (geometry * 31L + Float.floatToIntBits(progress)) * 7L + leadBit;
            var frames = animFramesCache.get(group);
            if (frames != null && frames.matchesSingle(bodyGid, stateSig)) {
                frames.finishInterpolation();
                builder.addGroup(frames.frames[0]);
                return;
            }

            // Bind pose geometry stays constant. Only the pose changes while the door moves.
            var parts = workbenchParts(builder, assets, wb, "dr", sig, root, false,
                    RenderPose.IDENTITY, mergeRigid, leading, (id, lookup) ->
                    CustomSceneEmitter.buildWorkbenchRootSplitMeshes(
                            id, 1L, root, 0, 0, 0, lookup, wb::hasTexture));
            Cell cell = entry.cell();
            RenderPose pose = CustomSceneEmitter.emitWorkbenchDoorPose(
                    cell.x() + 0.5, cell.y(), cell.z() + 0.5, root, progress);
            var previous = previousPose(frames, bodyGid, pose);
            var frame = new ActionGroupFrame(group, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                    nextRev(group, geometry * 7L + leadBit), pose, previous, parts, InstanceParams.DEFAULT);
            cacheSingleFrame(frames, stateSig, frame);
            builder.addGroup(frame);
        }

        private void emitWorkbenchCoupler(DynamicCellEntry entry, WorkbenchModels.Node root, WorkbenchAssets wb,
                boolean isLeading, int leadBit) {
            var cs = root.couplerSpec() != null ? root.couplerSpec() : WorkbenchModels.CouplerSpec.DEFAULT;
            long couplerGid = ActionGroupId.forMovingPart(carId, "wb_cpl:" + entry.cellKey() + ":" + root.id());
            DynamicCellEntry hook = cellIndex.workbenchCouplers().get(couplerGid);
            if (hook == null) {
                hook = DynamicCellEntry.workbench(entry, WorkbenchModels.toCellCouplerSpec(cs));
            }
            Vec pivot = hook.wbCoupler().pivotInCarBody();
            Face effFacing = hook.facing();
            CoupledPartner cp = partners.resolve(couplerGid, hook, ctx);
            double restDx = cs.contactX() - cs.pivotX();
            double restDz = cs.contactZ() - cs.pivotZ();
            double restYaw = Math.hypot(restDx, restDz) > 1e-4
                    ? Math.atan2(-restDx, -restDz)
                    : facingYawRadians(effFacing);
            double smoothYaw = armYaw(couplerGid, pivot, restYaw, cp);
            double deltaYaw = Math.atan2(Math.sin(smoothYaw - restYaw), Math.cos(smoothYaw - restYaw));
            long rSig = root.renderSignature();
            var parts = workbenchParts(builder, assets, wb, "cp", rSig, root, false,
                    RenderPose.IDENTITY, mergeRigid, isLeading, (id, lookup) ->
                    CustomSceneEmitter.buildWorkbenchRootSplitMeshes(id, 1L, root,
                            -cs.pivotX(), -cs.pivotY(), -cs.pivotZ(), lookup, wb::hasTexture));
            long structSig = (rSig * 31L + wb.readyMask) * 7L + leadBit;
            RenderPose couplerPose = RenderPose.rigid(pivot, Quat.rotationY(deltaYaw));
            emitRigidMovingGroupCached(builder, couplerGid, bodyGid, ActionGroupFrame.GroupKind.COUPLER,
                    couplerPose, structSig, structSig, () -> parts, InstanceParams.DEFAULT, liveChildren);
        }

        private void emitNestedWorkbench(long chaserGid, Cell cell, CachedStaticAttachment cached,
                boolean isLeading, int leadBit, float doorProg) {
            // Legacy scenes may animate a door inside a non-door parent. Rebuild just this cell.
            var cfg = cached.wbCfg;
            var wb = cached.wbAssets;
            liveChildren.add(chaserGid);
            long cfgSig = cfg.renderSignature();
            long meshSig = (cfgSig * 31L + Float.floatToIntBits(doorProg) * 17L + wb.readyMask) * 7L + leadBit;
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
                boolean lit = !mergeRigid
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
        }
    }

    static boolean isPaint(String path) {
        return switch (path) {
            case "free_paint_panel", "free_paint_roof", "free_paint_omni" -> true;
            default -> false;
        };
    }

    /** Shared with the host's cutout sampler so both resolve the same authored panel. */
    public static PaintModelCache.Key paintKey(BlockStateData state) {
        return state.blockId().isHexie() ? paintKey(state, DynamicCellIndex.parseFace(state.properties().get("facing"))) : null;
    }

    private static PaintModelCache.Key paintKey(BlockStateData b, Face facing) {
        return switch (b.blockId().path()) {
            case "free_paint_panel" -> new PaintModelCache.Key(facing,
                    b.payloadAs(FreePaintPanelCellData.class).map(PanelConfig::fromCellData)
                            .orElse(PanelConfig.DEFAULT), null, false, null);
            case "free_paint_roof" -> new PaintModelCache.Key(facing, null,
                    b.payloadAs(FreePaintRoofCellData.class).map(RoofConfig::fromCellData)
                            .orElse(RoofConfig.DEFAULT), Boolean.parseBoolean(b.properties().get("open")), null);
            case "free_paint_omni" -> new PaintModelCache.Key(facing, null, null, false,
                    b.payloadAs(FreePaintOmniCellData.class).map(OmniConfig::fromCellData)
                            .orElse(OmniConfig.DEFAULT));
            default -> null;
        };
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
                    raw, List.of(), List.of(), null, List.of(), List.of(), Set.of(), Double.NaN);
            attachmentsCacheByCarriage.put(carId, empty);
            return empty;
        }
        List<StickerEntry> carWindows = null;
        List<StickerEntry> carDecals = null;
        List<StickerEntry> projected = null;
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
                if (sp.fragment() != null) {
                    if (projected == null) projected = new ArrayList<>();
                    projected.add(se);
                    continue; // Frozen geometry never enters the window / legacy projection pipeline.
                }
                if (se.mode() == StickerMode.WINDOW) {
                    if (carWindows == null) carWindows = new ArrayList<>(4);
                    carWindows.add(se);
                } else if (se.mode() == StickerMode.DECAL && se.decal().hasImage()) {
                    if (carDecals == null) carDecals = new ArrayList<>(4);
                    carDecals.add(se);
                } else {
                    continue;
                }
                if (stickeredCells == null) stickeredCells = new HashSet<>(8);
                for (Cell cell : se.footprint()) stickeredCells.add(cell);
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
                projected == null ? null : new DecalBatch(projected),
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

    // Each panel occupies a distinct local cell. Map.copyOf has no iteration-order
    // guarantee, but the persistent cut mesh uses the exact triangle order in its key.
    // Do not sort the windows or decals: their application order can be visible.
    static void orderPaintPanels(List<ModelPartRef> parts) {
        parts.sort((a, b) -> {
            var p = a.localPose().translation();
            var q = b.localPose().translation();
            int x = Double.compare(p.x(), q.x());
            if (x != 0) return x;
            int y = Double.compare(p.y(), q.y());
            return y != 0 ? y : Double.compare(p.z(), q.z());
        });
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
            UUID carId, long bodyGid, DynamicCellIndex index, CachedCarriageAttachments attachments,
            AssetAvailability assets, RenderSubmission.Builder builder) {
        long generation = assets.assetGeneration();
        CachedCarriageRigidBundle cached = rigidBundleByCarriage.get(carId);
        if (cached != null && cached.cellsRef == index.sourceCells()
                && cached.attachmentsRef == attachments.sourceAttachments && cached.bodyGid == bodyGid
                && cached.assetGen == generation && Double.compare(cached.floorOffset, attachments.floorOffset(index)) == 0) {
            return cached;
        }
        var assembly = new RigidAssembly(carId, bodyGid, index, attachments, assets, builder);
        assembly.collect();
        var bundle = new CachedCarriageRigidBundle(assembly, generation);
        rigidBundleByCarriage.put(carId, bundle);
        return bundle;
    }

    /** Collect only on a layout or asset change. The cached result never retains the current frame builder. */
    private final class RigidAssembly {
        private final long bodyGid, stickeredPaintGid;
        private final DynamicCellIndex index;
        private final CachedCarriageAttachments attachments;
        private final double floorOffset;
        private final AssetAvailability assets;
        private final RenderSubmission.Builder builder;
        private final List<ModelPartRef> rigidParts = new ArrayList<>(32);
        private final List<DynamicCellEntry> nonRigid = new ArrayList<>(12);
        private final List<Cell> racks = new ArrayList<>();
        private long rigidSig = 17L;

        private Set<String> wbHashes;
        private Map<String, Boolean> paintReady;
        private PaintModelCache.Batch paintBatch;
        private boolean needRoofDef, needOmniDef;
        private List<ModelPartRef> stickeredParts;
        private Set<Cell> stickeredCells;
        private long stickeredSig = 23L;
        private ActionGroupFrame stickeredPaintFrame;
        private List<OpeningCutoutSubmission> stickeredPaintOpenings = List.of();

        RigidAssembly(UUID carId, long bodyGid, DynamicCellIndex index, CachedCarriageAttachments attachments,
                      AssetAvailability assets, RenderSubmission.Builder builder) {
            this.bodyGid = bodyGid;
            this.stickeredPaintGid = ActionGroupId.forMovingPart(carId, "stickered_paint");
            this.index = index;
            this.attachments = attachments;
            this.floorOffset = attachments.floorOffset(index);
            this.assets = assets;
            this.builder = builder;
        }

        void collect() {
            for (var payload : attachments.attachedBogeys) {
                addBogey(BogeyTop.attached(payload), payload.anchorCell());
            }
            for (var entry : index.dynamicCells()) collectCell(entry);
            if (stickeredParts != null) buildStickeredPaint();
        }

        CarriageRigidMerge merge() {
            if (rigidParts.isEmpty()) return CarriageRigidMerge.EMPTY;
            long signature = rigidSig ^ (rigidParts.size() * 0x9E3779B97F4A7C15L);
            return new CarriageRigidMerge(List.copyOf(rigidParts), signature);
        }

        private void collectCell(DynamicCellEntry entry) {
            if (entry.arm() != null) {
                nonRigid.add(entry);
                return;
            }
            Cell cell = entry.cell();
            BlockStateData state = entry.state();
            String path = state.blockId().path();
            Face facing = entry.facing();
            if (isStandaloneBogeyBlock(state)) {
                addBogey(BogeyTop.standalone(state), cell);
            } else if ("suitcase".equals(path)) {
                return;
            } else if (isFreePlaceBlock(state)) {
                addFreePlace(cell, resolveFreePlaceConfig(state));
            } else if (isPaint(path)) {
                addPaint(cell, paintKey(state, facing));
            } else if ("model_workbench".equals(path)) {
                addWorkbench(entry);
            } else if (isCustomRenderedDoorPath(path)) {
                if ("upper".equalsIgnoreCase(state.properties().get("half"))) return;
                addDoorFrame(entry, path);
                nonRigid.add(entry);
            } else if ("ss7d_head".equals(path)) {
                addSidePlates(entry);
                nonRigid.add(entry);
            } else if ("articulated_seat".equals(path)) {
                String geometry = CarriageRenderEmitter.blockStateGeometryId(state);
                rigidParts.add(ModelPartRef.of(geometry, "solid",
                        RenderPose.translated(cell.x(), cell.y() - floorOffset, cell.z())));
                rigidSig = rigidSig * 31L + Objects.hash(cell, geometry, floorOffset);
            } else if (isStandaloneCouplerPath(path)) {
                addCouplerBase(cell, facing, defaultCouplerModelId(path));
                nonRigid.add(entry);
            } else if (willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost.isOmniConsolePath(path)) {
                nonRigid.add(entry);
            } else if (willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.isConsoleBlockPath(path)) {
                var kind = ConsoleKind.fromBlockPath(path);
                if (kind == ConsoleKind.CRH2A_STANDARD) return;
                addConsole(cell, facing, kind);
                nonRigid.add(entry);
            } else if (isBlockStateDoor(path) || isObjEndFacePath(path)
                    || EndFaceDeformEmitter.isSupportedEndFace(path)
                    || "crh1a_head".equals(path) || "cr200j_front".equals(path)
                    || isLivePisCell(path, state.properties())) {
                nonRigid.add(entry);
            }
        }

        private void addBogey(BogeyTop top, Cell cell) {
            top.appendParts(rigidParts, cell);
            rigidSig = rigidSig * 31L + top.signature(cell);
        }

        private void addFreePlace(Cell cell, FreePlaceConfig cfg) {
            String geometry = freePlaceGeometry(cfg, builder, assets);
            RenderPose fpPose = CustomSceneEmitter.computeFreePlacePose(cell, cfg);
            boolean rack = cfg.model() == FreePlaceModel.LUGGAGE_RACK;
            if (rack) racks.add(cell);
            rigidParts.add(ModelPartRef.of(geometry, rack ? LuggageRackMesh.MATERIAL_ID : "atlas:blocks", fpPose));
            rigidSig = rigidSig * 31L + Objects.hash(cell, rack ? geometry : cfg.modelId(), cfg.yaw(), cfg.pitch(), cfg.roll(),
                    cfg.offsetX(), cfg.offsetY(), cfg.offsetZ());
        }

        private void addPaint(Cell cell, PaintModelCache.Key key) {
            needRoofDef |= key.roof() != null;
            needOmniDef |= key.omni() != null;
            if (paintBatch == null) {
                // One availability snapshot for the descriptor, mesh and texture requests.
                paintReady = new LinkedHashMap<>();
                paintBatch = paintModels.new Batch(
                        hash -> paintReady.computeIfAbsent(hash, assets::hasTexture),
                        id -> !emittedSharedProceduralGeomIds.add(id) || assets.hasCompiledGeometry(id, 1L),
                        builder::addProceduralMesh);
            }
            var model = paintBatch.resolve(key, hash -> assets.bindPaintFallback(key, hash));
            ModelPartRef part = model.place(cell.x(), cell.y(), cell.z());
            if (!attachments.stickeredCells.contains(cell)) {
                rigidParts.add(part);
                rigidSig = paintPartSignature(rigidSig, model, cell);
                return;
            }
            if (stickeredParts == null) {
                stickeredParts = new ArrayList<>(8);
                stickeredCells = new HashSet<>(8);
            }
            stickeredParts.add(part);
            stickeredCells.add(cell);
            stickeredSig = paintPartSignature(stickeredSig, model, cell);
        }

        private void buildStickeredPaint() {
            orderPaintPanels(stickeredParts);
            var openings = new ArrayList<OpeningCutoutSubmission>(4);
            for (var window : attachments.carWindows) addOpening(window, 17L, openings);
            for (var decal : attachments.carDecals) {
                if (assets.hasDecalTexture(decal.decal().imageHash())) addOpening(decal, 19L, openings);
            }
            stickeredPaintOpenings = List.copyOf(openings);
            long revision = nextRev(stickeredPaintGid, stickeredSig ^ (stickeredParts.size() * 0x517CC1B727220A95L));
            stickeredPaintFrame = new ActionGroupFrame(
                    stickeredPaintGid, bodyGid, ActionGroupFrame.GroupKind.ATTACHMENT, revision,
                    RenderPose.IDENTITY, Optional.empty(), List.copyOf(stickeredParts), InstanceParams.DEFAULT);
        }

        private void addOpening(StickerEntry sticker, long salt, List<OpeningCutoutSubmission> openings) {
            if (!intersectsCellSet(sticker.footprint(), stickeredCells)) return;
            openings.add(sticker.toChannelFSubmission(stickeredPaintGid, openings.size() + 1L, false));
            stickeredSig = stickeredSig * 31L + sticker.id().hashCode() * salt + sticker.revision();
        }

        private void addWorkbench(DynamicCellEntry entry) {
            var cfg = entry.state().payloadAs(ModelWorkbenchCellData.class)
                    .map(WorkbenchModels::fromCellData).orElse(WorkbenchModels.SceneConfig.EMPTY);
            DoorTiming doors = cfg.doorTiming();
            // Nested doors and directional lamps need the complete live hierarchy.
            if (doors.hasNestedDoors() || CustomSceneEmitter.hasAnyDirectionalLampNode(cfg)) {
                nonRigid.add(entry);
                return;
            }
            boolean split = doors.hasDoors() || hasTopLevelCouplerRoot(cfg);
            if (split) {
                nonRigid.add(entry);
                if (!hasVisibleStaticRoots(cfg, false)) return;
            }

            var wb = new WorkbenchAssets(cfg, assets, split);
            if (!wb.textureHashes.isEmpty()) {
                if (wbHashes == null) wbHashes = new java.util.LinkedHashSet<>();
                wbHashes.addAll(wb.textureHashes);
            }
            long signature = split ? workbenchStaticSignature(cfg, false) : cfg.renderSignature();
            Cell cell = entry.cell();
            rigidParts.addAll(workbenchParts(builder, assets, wb, split ? "st" : "cfg", signature, null, false,
                    translation(cell), true, true, (id, lookup) -> split
                    ? CustomSceneEmitter.buildWorkbenchStaticSplitMeshes(id, 1L, cfg, true, false, false,
                            0.5, 0.0, 0.5, lookup, wb::hasTexture)
                    : CustomSceneEmitter.buildWorkbenchSplitMeshes(id, 1L, cfg, 0.0f, lookup, wb::hasTexture)));
            rigidSig = (rigidSig * 31L + (signature * 31L + wb.readyMask)) ^ cell.hashCode();
        }

        private void addDoorFrame(DynamicCellEntry entry, String path) {
            Cell cell = entry.cell();
            Face facing = entry.facing();
            boolean leftSide = !"right".equalsIgnoreCase(entry.state().properties().get("hinge"));
            boolean hasFrame = supportsPassengerDoorFrame(path)
                    && entry.state().payloadAs(DoorCellData.class).map(DoorCellData::passengerFrame).orElse(true);
            var parts = emitDoorFrameParts(path, facing, leftSide, hasFrame);
            if (parts.isEmpty()) return;
            addParts(parts, translation(cell));
            rigidSig = rigidSig * 31L + Objects.hash(cell, "dframe", path, facing.ordinal(), leftSide, hasFrame);
        }

        private void addSidePlates(DynamicCellEntry entry) {
            var head = entry.state().payloadAs(HeadCellData.Ss7dHead.class).orElse(HeadCellData.Ss7dHead.DEFAULT);
            if (!head.hasSidePlates()) return;
            Cell cell = entry.cell();
            Face facing = entry.facing();
            var pose = translation(cell).compose(SignageSurfaceEmitter.blockFacingPose(new Cell(0, 0, 0), facing));
            rigidParts.add(new ModelPartRef(
                    CouplerRenderEmitter.SS7D_HEAD_SIDE_PLATES, "cutout", pose, InstanceParams.DEFAULT));
            rigidSig = rigidSig * 31L + Objects.hash(cell, "ss7d_plates", facing.ordinal());
        }

        private void addCouplerBase(Cell cell, Face facing, String modelId) {
            var parts = CouplerRenderEmitter.emitAttachedBase(modelId, facing);
            if (parts.isEmpty()) return;
            addParts(parts, RenderPose.translated(cell.x(), cell.y() - floorOffset, cell.z()));
            rigidSig = rigidSig * 31L + Objects.hash(cell, "cbase", modelId, facing.ordinal(), floorOffset);
        }

        private void addConsole(Cell cell, Face facing, ConsoleKind kind) {
            var parts = DrivingConsoleVisualEmitter.emitConsoleStaticParts(kind, facing);
            if (parts.isEmpty()) return;
            addParts(parts, translation(cell));
            rigidSig = rigidSig * 31L + Objects.hash(cell, "cab_static", kind.ordinal(), facing.ordinal());
        }

        private static RenderPose translation(Cell cell) {
            return RenderPose.translated(cell.x(), cell.y(), cell.z());
        }

        private void addParts(List<ModelPartRef> parts, RenderPose anchor) {
            for (var part : parts) {
                var pose = part.localPose().equals(RenderPose.IDENTITY) ? anchor : anchor.compose(part.localPose());
                rigidParts.add(new ModelPartRef(part.geometryId(), part.materialId(), pose, part.params()));
            }
        }
    }

    private static boolean intersectsCellSet(Iterable<Cell> affected, Set<Cell> target) {
        if (target == null || target.isEmpty()) return false;
        for (Cell c : affected) {
            if (target.contains(c)) return true;
        }
        return false;
    }

    static RenderPose buildBolsterLocalPose(BogeyRenderEmitter.BogeyTopPlacement tp, boolean xAxis, String type) {
        Vec bo = tp.bolsterOffset();
        // Standalone bolster meshes are authored along Z, with no axis blockstate rotation.
        if (xAxis && BogeyRenderEmitter.isArticulatedPlate(type)) {
            return RenderPose.rigid(new Vec(bo.x(), bo.y(), bo.z() + 1), Quat.rotationY(Math.PI / 2));
        }
        if (tp.mirrorAlongAxis()) {
            if (xAxis) {
                return RenderPose.mirrored(new Vec(1.0 + bo.x(), bo.y(), bo.z()), Quat.IDENTITY, true, false, false);
            }
            return RenderPose.mirrored(new Vec(bo.x(), bo.y(), 1.0 + bo.z()), Quat.IDENTITY, false, false, true);
        }
        return RenderPose.translated(bo.x(), bo.y(), bo.z());
    }

    private static boolean isStandaloneDisplay(String path) {
        return path.contains("electronic_signage") || path.contains("carriage_number_display");
    }

    static boolean isLivePisCell(String path, Map<String, String> props) {
        if (isStandaloneDisplay(path)) return true;
        String displays = PanelDisplayLayout.visibleMount(props);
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
            emitFixedSignage(carKey, bodyGid, cell, b, dce.facing(), triangleSource, keys, temp);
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
            Collection<String> liveSurfaces,
            RenderSubmission.Builder builder) {
        String displaysProp = Objects.requireNonNullElse(PanelDisplayLayout.visibleMount(props), "none");
        PanelDisplayLayout mount = PanelDisplayLayout.fromName(displaysProp);
        boolean mountedDisplay = mount != PanelDisplayLayout.NONE
                || (!"none".equalsIgnoreCase(displaysProp) && !displaysProp.isBlank());
        if (!mountedDisplay && !isStandaloneDisplay(path)) return;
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
            long rev = nextSurfaceRev(sid, bodyGid, Objects.hash(info, displaysProp, colOff, facing.ordinal(), props.get("hinge"), scrollBucket), liveSurfaces);
            emitCachedSurface(builder, sid, () -> {
                Optional<MountedDisplayLayout> layoutOpt = ctx.displayLayouts().layoutFor(b);
                RenderPose destPose = layoutOpt.filter(l -> l.signOrigin() != null)
                        .map(l -> l.poseAt(cell, l.signOrigin()))
                        .orElseGet(() -> blockBase.compose(RenderPose.translated(0.5 + colOff, yOff, 0.02)));
                return SignageSurfaceEmitter.buildPassengerDisplaySurface(sid, bodyGid, rev, destPose, info, false, elapsedSec);
            });
        }
        if (hasNum) {
            String sid = "cpis_n_" + cellId;
            long rev = nextSurfaceRev(sid, bodyGid, Objects.hash(info.carriageNumber(), displaysProp, colOff, facing.ordinal(), props.get("hinge")), liveSurfaces);
            emitCachedSurface(builder, sid, () -> {
                Optional<MountedDisplayLayout> layoutOpt = ctx.displayLayouts().layoutFor(b);
                RenderPose numPose = layoutOpt.filter(l -> l.numberOrigin() != null)
                        .map(l -> l.poseAt(cell, l.numberOrigin()))
                        .orElseGet(() -> blockBase.compose(RenderPose.translated(0.5 + colOff + (hasDest ? 0.42 : 0.0), yOff, 0.02)));
                return SignageSurfaceEmitter.buildPassengerDisplaySurface(sid, bodyGid, rev, numPose, info, true, elapsedSec);
            });
        }
    }

    // ==================== Typed Signage & PIS Emission ====================

    private void emitFixedSignage(
            String carKey,
            long bodyGid,
            Cell cell,
            BlockStateData b,
            Face facing,
            PartTriangleSource triangleSource,
            Collection<String> liveSurfaces,
            RenderSubmission.Builder builder) {
        String path = b.blockId().path();
        if (isStandaloneDisplay(path)) return;
        Map<String, String> props = b.properties();
        String cellId = carKey + "_" + cellUnderscoreKey(cell);
        if (EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)) {
            var markings = b.payloadAs(CouplerCellData.class).flatMap(CouplerCellData::endFace25g)
                    .orElse(CouplerCellData.EndFace25gMarkingsData.DEFAULT);
            String sid = "cef25_" + cellId;
            long rev = nextSurfaceRev(sid, bodyGid, Objects.hash(markings, facing.ordinal()), liveSurfaces);
            HeadPlateSurfaceEmitter.emitCarriage25gEndFace(builder, sid, bodyGid, rev, cell, facing, markings);
            return;
        }
        if ("ss7d_head".equals(path)) {
            var ss7d = b.payloadAs(HeadCellData.Ss7dHead.class).orElse(HeadCellData.Ss7dHead.DEFAULT);
            String sid = "chead_" + cellId;
            long rev = nextSurfaceRev(sid, bodyGid, Objects.hash(ss7d, facing.ordinal()), liveSurfaces);
            HeadPlateSurfaceEmitter.emitSs7dNumberPlates(builder, sid, bodyGid, rev, cell, facing, ss7d);
            return;
        }

        Optional<SignageCellData.LacqueredBoard> lbOpt = b.payloadAs(SignageCellData.LacqueredBoard.class);
        if (lbOpt.isPresent() || "laquered_board_block".equals(path) || "laquered_board".equals(path) || path.contains("lacquered_board")) {
            SignageCellData.LacqueredBoard lb = lbOpt.orElse(SignageCellData.LacqueredBoard.DEFAULT);
            String sid = "clb_" + cellId;
            long rev = nextSurfaceRev(sid, bodyGid, Objects.hash(lb, facing.ordinal()), liveSurfaces);
            emitCachedSurface(builder, sid, () ->
                    SignageSurfaceEmitter.buildLacqueredBoardSurface(sid, bodyGid, rev, cell, facing, lb));
            return;
        }

        Optional<SignageCellData.CarriageTypeSign> ctsOpt = b.payloadAs(SignageCellData.CarriageTypeSign.class);
        if (ctsOpt.isPresent() || "train_bottom_panel_block".equals(path) || path.contains("carriage_type_sign")) {
            SignageCellData.CarriageTypeSign cts = ctsOpt.orElse(SignageCellData.CarriageTypeSign.DEFAULT);
            boolean mirror = "true".equalsIgnoreCase(props.get("open")) || "true".equalsIgnoreCase(props.get("mirror"));
            String sid = "cts_" + cellId;
            long rev = nextSurfaceRev(sid, bodyGid, Objects.hash(cts, mirror, facing.ordinal()), liveSurfaces);
            emitCachedSurface(builder, sid, () ->
                    SignageSurfaceEmitter.buildCarriageTypeSignSurface(sid, bodyGid, rev, cell, facing, mirror, cts));
            return;
        }

        Optional<SignageCellData.CarriageNoSign> cnoOpt = b.payloadAs(SignageCellData.CarriageNoSign.class);
        if (cnoOpt.isPresent() || "train_no_block".equals(path) || path.contains("carriage_no_sign")) {
            SignageCellData.CarriageNoSign cno = cnoOpt.orElse(SignageCellData.CarriageNoSign.DEFAULT);
            String sid = "cno_" + cellId;
            long rev = nextSurfaceRev(sid, bodyGid, Objects.hash(cno, facing.ordinal()), liveSurfaces);
            emitCachedSurface(builder, sid, () ->
                    SignageSurfaceEmitter.buildCarriageNoSignSurface(sid, bodyGid, rev, cell, facing, cno));
            return;
        }

        Optional<SignageCellData.TrainSpeedSign> tspOpt = b.payloadAs(SignageCellData.TrainSpeedSign.class);
        if (tspOpt.isPresent() || "train_speed_block".equals(path) || path.contains("speed_sign")) {
            SignageCellData.TrainSpeedSign tsp = tspOpt.orElse(SignageCellData.TrainSpeedSign.DEFAULT);
            SlabTypes slabType = SlabTypes.fromName(props.get("type"), SlabTypes.S25B);
            boolean upperHeight = slabType.usesUpperSpeedSignHeight();
            String sid = "csp_" + cellId;
            long rev = nextSurfaceRev(sid, bodyGid, Objects.hash(tsp, upperHeight, facing.ordinal()), liveSurfaces);
            emitCachedSurface(builder, sid, () ->
                    SignageSurfaceEmitter.buildTrainSpeedSignSurface(sid, bodyGid, rev, cell, facing, upperHeight, tsp));
            return;
        }

        if ("crh2a_head".equals(path) || "crh2a_physical_head".equals(path)) {
            Optional<HeadCellData.Crh2Head> crh2Opt = b.payloadAs(HeadCellData.Crh2Head.class);
            if (crh2Opt.isPresent() && !crh2Opt.get().number().isBlank()) {
                String sid = "chead_" + cellId;
                long rev = nextSurfaceRev(sid, bodyGid, Objects.hash(path, crh2Opt.get().number(), facing.ordinal()), liveSurfaces);
                HeadPlateSurfaceEmitter.emitCrh2aHeadNumber(builder, sid, bodyGid, rev, cell, facing, crh2Opt.get());
            }
            return;
        }

        Optional<SignageCellData.GroundStationSign> gssOpt = b.payloadAs(SignageCellData.GroundStationSign.class);
        if (gssOpt.isPresent() || "ground_station_sign".equals(path)) {
            if (!props.containsKey("part") || Integer.toString(GroundStationSignService.ROOT_PART_INDEX).equals(props.get("part"))) {
                SignageCellData.GroundStationSign gss = gssOpt.orElse(SignageCellData.GroundStationSign.DEFAULT);
                GroundStationSignService.SignContent content = GroundStationSignService.SignContent.fromFields(
                        gss.fields().toArray(new String[0]), gss.fontStyle());
                String prefix = "cgss_" + carKey;
                long rev = nextSurfaceRev(prefix + "_" + cellUnderscoreKey(cell), bodyGid, Objects.hash(gss, facing.ordinal()), liveSurfaces);
                GroundStationSignService.emitSurfaces(builder, prefix, bodyGid, rev, cell, facing, content);
            }
            return;
        }

        b.payloadAs(SignageCellData.VehicleMarkingPanel.class).ifPresent(panel ->
                emitPanelMarkings(builder, liveSurfaces, cellId, bodyGid, cell, facing, b, panel, triangleSource));
    }

    private void emitPanelMarkings(RenderSubmission.Builder builder, Collection<String> liveSurfaces, String cellId,
                                   long bodyGid, Cell cell, Face facing, BlockStateData block,
                                   SignageCellData.VehicleMarkingPanel panel, PartTriangleSource triangles) {
        if (!panel.hasMarkings() || !"0".equals(block.propertyOrDefault("part", "0"))) return;
        String path = block.blockId().path();
        boolean rightHinge = "right".equalsIgnoreCase(block.properties().get("hinge"));
        AABB area = resolveMarkingBounds(path, rightHinge);
        int slots = PanelAttachmentPicker.markingSlots(area);
        PanelMarkingProfile profile = PanelMarkingProfile.inferFromModelName(path);
        String sid = "cmrk_" + cellId;
        long rev = nextSurfaceRev(sid, bodyGid, Objects.hash(panel, block.blockId(), block.properties()), liveSurfaces);
        emitCachedSurface(builder, sid, () -> {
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
            Collection<String> liveSurfaces,
            RenderSubmission.Builder builder) {
        if (anchorCell == null || sap == null) return;
        Face facing = sap.facing();
        String sidBase = "csatt_" + carKey + "_" + shortId(attachmentId);
        if (sap.signageData().isPresent()) {
            SignageCellData sd = sap.signageData().get();
            long rev = nextSurfaceRev(sidBase, bodyGid, Objects.hash(sd, facing.ordinal(), sap.leftSide(), anchorCell), liveSurfaces);
            emitCachedSurface(builder, sidBase, () -> {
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
            long rev = nextSurfaceRev(sidBase, bodyGid, Objects.hash(sap, anchorCell), liveSurfaces);
            emitCachedSurface(builder, sidBase, () -> {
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
        boolean isCovered = isCoveredCoupler(modelId);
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

    static Vec contactPointForCoupler(String modelOrPath) {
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

    private static String freePlaceGeometry(FreePlaceConfig cfg, RenderSubmission.Builder builder, AssetAvailability assets) {
        if (cfg.model() != FreePlaceModel.LUGGAGE_RACK) return "block:" + cfg.model().blockId();
        var mesh = LuggageRackMesh.of(cfg.rackProfile());
        // Deduplicate within this submission only. No per-carriage history of every slider position.
        if (!assets.hasCompiledGeometry(mesh.geometryId(), mesh.revision())) {
            for (var existing : builder.proceduralMeshes()) {
                if (existing.geometryId().equals(mesh.geometryId())) return mesh.geometryId();
            }
            builder.addProceduralMesh(mesh);
        }
        return mesh.geometryId();
    }

    private static FreePlaceConfig resolveFreePlaceConfig(BlockStateData b) {
        return FreePlaceConfig.fromCellData(b.blockId(), b.payloadAs(FreePlaceCellData.class).orElse(null));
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
        CustomSceneEmitter.forEachPaintDefault(assets.builtinDefaultTextures(), includeRoofSlots, includeOmniFaces,
                pendingTextures::putIfAbsent);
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
            if (!se.footprint().contains(cell)) continue;
            sig = sig * 31L + se.id().hashCode() * 17L + se.revision();
            emitCellLocalSticker(builder, childGid, (childGid << 8) ^ (seq++), cell, se);
        }
        for (StickerEntry se : carDecals) {
            if (!se.footprint().contains(cell)) continue;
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

    ActionGroupFrame stationaryFrame(UUID car, Cell cell, String path) {
        String prefix = "model_workbench".equals(path) ? "wb:" : "fpl:";
        var cached = staticAttachmentCache.get(ActionGroupId.forMovingPart(car, prefix + cellKey(cell)));
        return cached == null ? null : cached.frame;
    }

    /** Read only the same frames submitted to the renderer. Never advance a chaser during picking. */
    void pickMovingParts(UUID car, Cell cell, BlockStateData state, MovingPartRay ray) {
        visitMovingParts(car, cell, state, false,
                (name, index, frame) -> ray.test(cell, state.blockId().path(), frame));
    }

    /** The channel and slot are local to a block, so they survive a change of world / carriage UUID. */
    @FunctionalInterface
    public interface PartVisitor {
        void visit(String channel, int slot, ActionGroupFrame frame);
    }

    void visitMovingParts(UUID car, Cell cell, BlockStateData state, boolean includeVisuals, PartVisitor sink) {
        String path = state.blockId().path();
        if (!state.blockId().isHexie()) {
            visitFrames(sink, "coupler", ActionGroupId.forCoupler(car, cellKey(cell)));
            return;
        }
        if (isCustomRenderedDoorPath(path) || isBlockStateDoor(path)) {
            if (!isBlockStateDoor(path) && "upper".equals(state.properties().get("half"))) return;
            visitFrames(sink, "door", ActionGroupId.forMovingPart(car, "door:" + cellKey(cell)));
        } else if (isObjEndFacePath(path)) {
            visitFrames(sink, "endface", ActionGroupId.forMovingPart(car, "endface:" + cellKey(cell)));
        } else if (EndFaceDeformEmitter.isSupportedEndFace(path)) {
            if (EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)) {
                visitFrames(sink, "ef_door", EndFaceDeformEmitter.endFaceGroupId(car, "ef_door:" + cellKey(cell)));
            }
            visitFrames(sink, "ef_arm", ActionGroupId.forCoupler(car, "ef_arm:" + cellKey(cell)));
        } else if ("crh1a_head".equals(path)) {
            visitFrames(sink, "crh1head", ActionGroupId.forMovingPart(car, "crh1head:" + cellKey(cell)));
            visitFrames(sink, "crh1arm", ActionGroupId.forCoupler(car, "crh1arm:" + cellKey(cell)));
        } else if ("ss7d_head".equals(path)) {
            visitFrames(sink, "hook", ActionGroupId.forCoupler(car, "ss7d_hook:" + cellKey(cell)));
            if (includeVisuals) visitFrames(sink, "wiper", ActionGroupId.forMovingPart(car, "wiper:" + cellKey(cell)));
        } else if ("model_workbench".equals(path)) {
            if (includeVisuals) visitFrames(sink, "wb_static", ActionGroupId.forMovingPart(car, "wb_static:" + cellKey(cell)));
            var data = state.payloadAs(ModelWorkbenchCellData.class).orElse(null);
            if (data != null) for (var root : data.roots()) {
                if (root.visible() && root.nodeType() == ModelWorkbenchCellData.NodeType.DOOR) {
                    visitFrames(sink, "wb_door:" + root.id(), ActionGroupId.forMovingPart(car, "wb_door:" + cellKey(cell) + ":" + root.id()));
                } else if (root.visible() && root.nodeType() == ModelWorkbenchCellData.NodeType.COUPLER) {
                    visitFrames(sink, "wb_cpl:" + root.id(), ActionGroupId.forMovingPart(car, "wb_cpl:" + cellKey(cell) + ":" + root.id()));
                }
            }
        } else if (includeVisuals && isStandaloneCouplerPath(path)) {
            visitFrames(sink, "coupler", ActionGroupId.forCoupler(car, cellKey(cell)));
        } else if (includeVisuals && "cr200j_front".equals(path)) {
            visitFrames(sink, "fairing", ActionGroupId.forMovingPart(car, "cr200fair:" + cellKey(cell)));
        } else if (includeVisuals && willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.isConsoleBlockPath(path)) {
            visitFrames(sink, "cab", ActionGroupId.forMovingPart(car, "cab:" + cellKey(cell)));
        }
    }

    private void visitFrames(PartVisitor sink, String channel, long gid) {
        CachedAnimFrames group = animFramesCache.get(gid);
        if (group == null) return;
        for (int i = 0; i < group.frames.length; i++) sink.visit(channel, i, group.frames[i]);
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

    private long nextSurfaceRev(String surfaceId, long owner, long contentSig, Collection<String> liveSurfaces) {
        if (liveSurfaces != null) {
            liveSurfaces.add(surfaceId);
        }
        SurfaceState state = surfaceStates.computeIfAbsent(surfaceId, ignored -> new SurfaceState());
        if (!state.valid || state.owner != owner || state.signature != contentSig) {
            state.owner = owner;
            state.signature = contentSig;
            state.revision++;
            state.cached = null;
            state.valid = true;
        }
        return state.revision;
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

    static Vec outwardVector(Face facing) {
        return switch (facing) {
            case SOUTH -> new Vec(0.0, 0.0, 1.0);
            case EAST -> new Vec(1.0, 0.0, 0.0);
            case WEST -> new Vec(-1.0, 0.0, 0.0);
            default -> new Vec(0.0, 0.0, -1.0);
        };
    }

    static Vec rotatedBlockPoint(Cell cell, Face facing, Vec northLocal) {
        Vec p = InterCarriageVisualEmitter.blockFacingTransform(facing).transformPosition(northLocal);
        return new Vec(cell.x() + p.x(), cell.y() + p.y(), cell.z() + p.z());
    }

    private static Map<String, Double> toDoubleControls(Map<String, Integer> ints) {
        if (ints == null || ints.isEmpty()) return Map.of();
        Map<String, Double> out = new LinkedHashMap<>(ints.size());
        for (Map.Entry<String, Integer> e : ints.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                out.put(e.getKey(), e.getValue().doubleValue());
            }
        }
        return out;
    }

    private static Map<String, Double> smoothCustomControls(Map<String, Double> prev, Map<String, Integer> targetInts) {
        if ((prev == null || prev.isEmpty()) && (targetInts == null || targetInts.isEmpty())) return Map.of();
        Map<String, Double> next = new LinkedHashMap<>();
        boolean anyMoved = false;
        if (targetInts != null) {
            for (Map.Entry<String, Integer> e : targetInts.entrySet()) {
                String k = e.getKey();
                if (k == null || e.getValue() == null) continue;
                double target = e.getValue().doubleValue();
                double cur = prev != null && prev.containsKey(k) ? prev.get(k) : target;
                double diff = target - cur;
                double stepVal;
                if (Math.abs(diff) <= 0.015) {
                    stepVal = target;
                } else {
                    stepVal = cur + diff * 0.45;
                    anyMoved = true;
                }
                if (Math.abs(stepVal - cur) > 1e-6) anyMoved = true;
                next.put(k, stepVal);
            }
        }
        if (!anyMoved && prev != null && prev.size() == next.size()) {
            boolean identical = true;
            for (Map.Entry<String, Double> e : next.entrySet()) {
                Double pv = prev.get(e.getKey());
                if (pv == null || Math.abs(pv - e.getValue()) > 1e-6) {
                    identical = false;
                    break;
                }
            }
            if (identical) return prev;
        }
        return next;
    }

    private static Map<String, Double> lerpCustomControls(Map<String, Double> prev, Map<String, Double> curr, float partialTick) {
        if (curr == null || curr.isEmpty()) return Map.of();
        if (prev == null || prev == curr || partialTick >= 0.999f) return curr;
        Map<String, Double> out = new LinkedHashMap<>(curr.size());
        for (Map.Entry<String, Double> e : curr.entrySet()) {
            double c = e.getValue();
            double p = prev.getOrDefault(e.getKey(), c);
            out.put(e.getKey(), p + (c - p) * partialTick);
        }
        return out;
    }

    private static int hashSmoothControls(Map<String, Double> vals) {
        if (vals == null || vals.isEmpty()) return 0;
        int h = 1;
        for (Map.Entry<String, Double> e : vals.entrySet()) {
            h = 31 * h + e.getKey().hashCode();
            h = 31 * h + (int) Math.round(e.getValue() * 1000.0);
        }
        return h;
    }

    static String cellKey(Cell cell) {
        return cell.x() + "," + cell.y() + "," + cell.z();
    }

    private static String cellUnderscoreKey(Cell cell) {
        return cell.x() + "_" + cell.y() + "_" + cell.z();
    }

    /** A bogey attached to an existing floor needs only the bolster. */
    private record BogeyTop(
            String geometry, String type, int height, int longitudinal,
            boolean reversed, boolean xAxis, boolean headMounted, boolean attached) {
        static BogeyTop standalone(BlockStateData state) {
            BogeyCellData data = state.payloadAs(BogeyCellData.class).orElse(null);
            String type = data != null && !data.bogeyTypeId().isBlank()
                    ? data.bogeyTypeId() : BogeyRenderEmitter.normalizeKey(state.blockId().path());
            boolean headMounted = "true".equalsIgnoreCase(state.properties().get("head_mounted"))
                    || (data != null && data.headMounted());
            return new BogeyTop(CarriageRenderEmitter.blockStateGeometryId(state), type,
                    data != null ? data.floorHeight() : BogeyTuning.DEFAULT_HEIGHT,
                    data != null ? data.longitudinal() : 0, data != null && data.reversed(),
                    "x".equalsIgnoreCase(state.properties().get("axis")), headMounted, false);
        }

        static BogeyTop attached(BogeyAttachmentPayload attachment) {
            BogeyCellData data = attachment.bogey();
            boolean xAxis = attachment.xAxis();
            BlockStateData state = BogeySupportResolver.effectiveAttachedBogeyState(data, xAxis, null);
            return new BogeyTop(CarriageRenderEmitter.blockStateGeometryId(state),
                    data.bogeyTypeId().isBlank() ? "hexie:cw2" : data.bogeyTypeId(),
                    data.floorHeight(), data.longitudinal(), data.reversed(), xAxis, false, true);
        }

        // Separate groups carry their own cell transform. Only merged parts include it in their signature.
        int signature(Cell cell) {
            int hash = cell == null
                    ? Objects.hash(geometry, type, height, longitudinal, reversed, xAxis)
                    : Objects.hash(cell, geometry, type, height, longitudinal, reversed, xAxis);
            return attached ? hash : 31 * hash + Boolean.hashCode(headMounted);
        }

        void appendParts(List<ModelPartRef> parts, Cell cell) {
            var placement = BogeyRenderEmitter.computeTopPlacement(
                    type, height, longitudinal, headMounted, xAxis, true, reversed);
            RenderPose bolster = buildBolsterLocalPose(placement, xAxis, type);
            if (cell != null) bolster = RenderPose.translated(cell.x(), cell.y(), cell.z()).compose(bolster);
            parts.add(ModelPartRef.of(BogeyRenderEmitter.bolsterGeometry(type, geometry), "cutout", bolster));
            if (!attached && placement.showFloor()) {
                Vec offset = placement.floorOffset();
                RenderPose floor = cell == null
                        ? RenderPose.translated(offset.x(), offset.y(), offset.z())
                        : RenderPose.translated(cell.x() + offset.x(), cell.y() + offset.y(), cell.z() + offset.z());
                parts.add(ModelPartRef.of(geometry + BOGEY_FLOOR_SUFFIX, "cutout", floor));
            }
        }
    }

    private void emitBogeyTop(
            UUID carId, long bodyGid, Cell cell, String cellKey, BogeyTop top,
            CarriageFrame liveChildren, RenderSubmission.Builder builder) {
        List<ModelPartRef> parts = new ArrayList<>(2);
        top.appendParts(parts, null);
        long gid = ActionGroupId.forMovingPart(carId, (top.attached() ? "bogeyatt:" : "bogeytop:") + cellKey);
        liveChildren.add(gid);
        long rev = nextRev(gid, top.signature(null));
        builder.addGroup(new ActionGroupFrame(
                gid, bodyGid,
                bodyGid == ActionGroupFrame.ROOT_PARENT
                        ? ActionGroupFrame.GroupKind.STATIC_WORLD
                        : ActionGroupFrame.GroupKind.ATTACHMENT,
                rev,
                RenderPose.translated(cell.x(), cell.y(), cell.z()),
                Optional.empty(), parts, InstanceParams.DEFAULT));
    }

    private static String shortId(UUID id) {
        return id.toString();
    }
}
