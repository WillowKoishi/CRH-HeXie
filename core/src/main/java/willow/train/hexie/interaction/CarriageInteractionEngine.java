package willow.train.hexie.interaction;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import willow.train.hexie.base.collision.SeatLayout;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.carbody.CarbodyPartSwitches;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.carbody.PartCellLayoutCatalog;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.carbody.geometry.PackShapeCatalog;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistEnd;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceOccupancyPolicy;
import willow.train.hexie.packs.carriage25.Carriage25Pack;
import willow.train.hexie.packs.crh1a.Crh1aPack;
import willow.train.hexie.packs.crh2a.Crh2aPack;
import willow.train.hexie.packs.series25.Series25Pack;
import willow.train.hexie.packs.ss7d.Ss7dPack;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.WrenchProtocol;
import willow.train.hexie.running.bogey.WrenchSessionController;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.runtime.VehicleRuntime;
import willow.train.hexie.signage.PanelAttachmentPicker;
import willow.train.hexie.signage.PanelConversionCatalog;
import willow.train.hexie.signage.PanelDisplayLayout;
import willow.train.hexie.signage.PanelMarkingProfile;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignagePanelEnums.PanelAttachmentHitKind;
import willow.train.hexie.signage.SignagePanelEnums.PanelDisplayColumnKind;
import willow.train.hexie.signage.SignageToolService;
import willow.train.hexie.signage.SignageToolService.SignageEditorKind;
import willow.train.hexie.signage.SignageToolService.SignageTool;

/**
 * Pure-Java authoritative Z2 moving-carriage interaction router (leaf package {@code interaction}).
 *
 * <p>Unifies ALL moving-carriage right-click behaviors previously scattered across legacy Create
 * contraption handlers into one typed, server-authoritative pure-Java engine with zero MC/renderer
 * imports:
 * <ul>
 *   <li>Strict security validation: finite hit/eye coordinates, spectator rejection, O(1) dimension
 *       matching via {@link ConsistTopology#isInDimension(String)}, {@value #MAX_INTERACT_REACH_M}m
 *       world reach check, and {@code mayBuild} gating on all state-mutating actions while allowing
 *       seating even when {@code !mayBuild}.</li>
 *   <li>All 5 Carriage25G moving interactions ({@code carriage25g_folding_door},
 *       {@code carriage25g_endface_dc600}, {@code carriage25g_foldingdoor_ladder},
 *       {@code carriage25g_carport_mid/side}, {@code carriage25g_floor_dc600}).</li>
 *   <li>All 4 SS7D moving interactions ({@code ss7d_carport_mid}, {@code ss7d_carport_side},
 *       {@code ss7d_floor}, {@code ss7d_door}) plus {@code ss7d_head} plate &amp; coupler picking.</li>
 *   <li>CRH1A moving interactions ({@code crh1a_psg_door_member}, {@code crh1a_psg_door},
 *       {@code crh1a_floor} lateral bogey skirts, {@code crh1a_head} 32-tick nose cover &amp;
 *       state-driven release + Scharfenberg coupler).</li>
 *   <li>CRH2A moving interactions ({@code crh2a_endface} 4-variant cycle + coupler,
 *       {@code crh2a_carport_mid_antenna} multi-cell alternate cycle, {@code crh2a_head}
 *       ColoredBrush-only number edit, {@code crh2a_passenger_door*} / {@code crh2a_cab_door},
 *       and {@code crh2a_head_floor part==17} integrated DT206 head bogey wrench).</li>
 *   <li>ModelWorkbench moving doors &amp; colliders resolving anchor directly via typed
 *       {@link WorkbenchColliderCellData#anchorOffset()} without brute-force search.</li>
 *   <li>FreePaint roof moving Harmony Wrench crown toggle ({@code free_paint_roof}).</li>
 *   <li>Seating ({@code seat_yz}/{@code yz_seat22} 4-quadrant {@link SeatLayout}, {@code seat_rz},
 *       {@code crh2a_driver_seat}/{@code crh2a_cab_seat}, and {@code free_place} via
 *       {@link FreePlaceOccupancyPolicy}).</li>
 *   <li>Couplers: two-click coupling ({@value #MAX_COUPLING_DISTANCE_M}m max distance,
 *       {@value #SELECTION_TIMEOUT_TICKS} ticks = 30s timeout, facing &amp; line-of-sight checks,
 *       all 4 {@link ConsistEnd} pairs), uncoupling, approach cancellation, reversible rescue
 *       adapter mounting &amp; unconditional Creative refund on unmount, and cover-vs-head
 *       classification.</li>
 *   <li>Harmony Wrench moving bogey sessions ({@code REVERSE}, {@code HEIGHT}, {@code LONGITUDINAL})
 *       and signage editors ({@code contentOnly=true}, White Brush strictly remove-only,
 *       ColoredBrush-only head/25G editors) plus carriage decal lease cleanup via
 *       {@link CustomAssetLifecyclePolicy}.</li>
 * </ul>
 */
public final class CarriageInteractionEngine {

    /** Maximum authoritative world reach in metres for moving-carriage interactions. */
    public static final double MAX_INTERACT_REACH_M = 7.5;

    /** Additional reach tolerance in metres for fast-moving (300+ km/h) trains & protruding couplers. */
    public static final double MOVING_REACH_TOLERANCE_M = 4.0;

    /** Maximum Euclidean distance between coupled endpoints in metres (verbatim {@code SnapshotCouplerInteraction}). */
    public static final double MAX_COUPLING_DISTANCE_M = 8.0;

    /** Two-click coupler selection expiry in ticks (30 seconds at 20 TPS). */
    public static final long SELECTION_TIMEOUT_TICKS = 20L * 30L;

    /** Standard YZ/RZ/FreePlace passenger eye height in metres. */
    public static final double SEAT_EYE_HEIGHT = 1.2;

    /** Exact CRH2A driver seat north-facing eye position ({@code DriverSeatGeometry.original}). */
    public static final Vec CRH2A_DRIVER_SEAT_NORTH_EYE = new Vec(0.5, 0.875 + 14.0 / 16.0, 0.5);

    /** Exact CRH2A cab seat north-facing eye position ({@code crh2a_cab_seat_geometry.json}). */
    public static final Vec CRH2A_CAB_SEAT_NORTH_EYE = new Vec(0.125, 0.8125 + 14.0 / 16.0, 0.71875);

    // ---- Sound Event IDs (pure strings; zero MC SoundEvent imports) ----
    public static final String SOUND_IRON_DOOR_OPEN = "minecraft:block.iron_door.open";
    public static final String SOUND_IRON_DOOR_CLOSE = "minecraft:block.iron_door.close";
    public static final String SOUND_WOODEN_DOOR_OPEN = "minecraft:block.wooden_door.open";
    public static final String SOUND_WOODEN_DOOR_CLOSE = "minecraft:block.wooden_door.close";
    public static final String SOUND_IRON_TRAPDOOR_OPEN = "minecraft:block.iron_trapdoor.open";
    public static final String SOUND_IRON_TRAPDOOR_CLOSE = "minecraft:block.iron_trapdoor.close";
    public static final String SOUND_WOOL_BREAK = "minecraft:block.wool.break";

    // ---- Canonical Block IDs ----
    private static final BlockId BLOCK_C25G_FOLDING_DOOR = BlockId.hexie("carriage25g_folding_door");
    private static final BlockId BLOCK_C25G_ENDFACE = Carriage25Pack.ENDFACE_ID;
    private static final BlockId BLOCK_C25G_LADDER = BlockId.hexie("carriage25g_foldingdoor_ladder");
    private static final BlockId BLOCK_C25G_CARPORT_MID = BlockId.hexie("carriage25g_carport_mid");
    private static final BlockId BLOCK_C25G_CARPORT_SIDE = BlockId.hexie("carriage25g_carport_side");
    private static final BlockId BLOCK_C25G_FLOOR = BlockId.hexie("carriage25g_floor_dc600");

    private static final BlockId BLOCK_SS7D_CARPORT_MID = BlockId.hexie("ss7d_carport_mid");
    private static final BlockId BLOCK_SS7D_CARPORT_SIDE = BlockId.hexie("ss7d_carport_side");
    private static final BlockId BLOCK_SS7D_FLOOR = BlockId.hexie("ss7d_floor");
    private static final BlockId BLOCK_SS7D_DOOR = BlockId.hexie("ss7d_door");
    private static final BlockId BLOCK_SS7D_HEAD = Ss7dPack.HEAD_ID;

    private static final BlockId BLOCK_CRH1A_PSG_DOOR = BlockId.hexie("crh1a_psg_door");
    private static final BlockId BLOCK_CRH1A_PSG_DOOR_MEMBER = BlockId.hexie("crh1a_psg_door_member");
    private static final BlockId BLOCK_CRH1A_FLOOR = BlockId.hexie("crh1a_floor");
    private static final BlockId BLOCK_CRH1A_HEAD = Crh1aPack.HEAD_ID;
    private static final BlockId BLOCK_CRH1A_ENDFACE = Crh1aPack.ENDFACE_ID;
    private static final BlockId BLOCK_SCHARFENBERG_COUPLER = Crh1aPack.SCHARFENBERG_COUPLER_ID;

    private static final BlockId BLOCK_CRH2A_ENDFACE = Crh2aPack.ENDFACE_ID;
    private static final BlockId BLOCK_CRH2A_AUTO_COUPLER = Crh2aPack.AUTO_COUPLER_ID;
    private static final BlockId BLOCK_CRH2A_ANTENNA = BlockId.hexie("crh2a_carport_mid_antenna");
    private static final BlockId BLOCK_CRH2A_HEAD = SignageToolService.BLOCK_CRH2A_HEAD;
    private static final BlockId BLOCK_CRH2A_PSG_DOOR = BlockId.hexie("crh2a_passenger_door");
    private static final BlockId BLOCK_CRH2A_PSG_DOOR_WIDE = BlockId.hexie("crh2a_passenger_door_wide");
    private static final BlockId BLOCK_CRH2A_CAB_DOOR = BlockId.hexie("crh2a_cab_door");
    private static final BlockId BLOCK_CRH2A_DRIVER_SEAT = BlockId.hexie("crh2a_driver_seat");
    private static final BlockId BLOCK_CRH2A_CAB_SEAT = BlockId.hexie("crh2a_cab_seat");

    private static final BlockId BLOCK_GENERAL_JANNEY = Series25Pack.GENERAL_JANNEY_COUPLER_ID;
    private static final BlockId BLOCK_ISOLATION_DOOR_25BG = Series25Pack.ISOLATION_DOOR_25BG_ID;
    private static final BlockId BLOCK_SEAT_YZ = BlockId.hexie("seat_yz");
    private static final BlockId BLOCK_YZ_SEAT22 = BlockId.hexie("yz_seat22");
    private static final BlockId BLOCK_SEAT_RZ = BlockId.hexie("seat_rz");
    private static final BlockId BLOCK_WINDOW_25Z_LEVEL = BlockId.hexie("original_color_window_25z_level");
    private static final BlockId BLOCK_PANEL_25Z_MID = BlockId.hexie("panel_25z_original_mid");
    private static final BlockId BLOCK_PANTOGRAPH = BlockId.hexie("pantograph");

    private static final BlockId BLOCK_MODEL_WORKBENCH = BlockId.hexie("model_workbench");
    private static final BlockId BLOCK_MODEL_WORKBENCH_COLLIDER = BlockId.hexie("model_workbench_collider");
    private static final BlockId BLOCK_FREE_PAINT_ROOF = BlockId.hexie("free_paint_roof");
    private static final BlockId BLOCK_FREE_PLACE = BlockId.hexie("free_place");

    private static final List<String> SS7D_CENTER_CARPORT_APPEARANCES = List.of(
            "plain", "equipment_1", "equipment_2", "vent", "cables");
    private static final List<String> CRH2A_ENDFACE_VARIANTS = List.of(
            "original", "tilted", "horizontal_wired", "horizontal_plain");
    private static final List<String> CRH2A_ANTENNA_ALTERNATES = List.of(
            "false", "true", "cable", "flat");

    private static final double ENDPOINT_CELL_MATCH_TOLERANCE_SQ = 0.6 * 0.6;
    private static final int WORKBENCH_FALLBACK_SCAN_RANGE = 36;
    private static final double FACING_DOT_TOLERANCE = -1e-5;
    private static final double OVERLAP_DIST_SQ = 1e-8;

    private final ConsistManager consists;
    private final TrainSimulationWorld simulationWorld;
    private final CouplerRegistry couplerRegistry;
    private final CouplerCatalog couplerCatalog;
    private final BogeyRegistry bogeyRegistry;
    private final WrenchSessionController wrenchSessions;
    private final CustomAssetLifecyclePolicy assetLifecycle;

    private final Map<UUID, CouplerSelection> couplerSelections = new ConcurrentHashMap<>();

    // =========================================================================
    // Public API Types
    // =========================================================================

    /** Optional platform callback testing whether solid world terrain obstructs the segment between two couplers. */
    @FunctionalInterface
    public interface BlockObstructionChecker {
        boolean isObstructed(String dimensionId, Vec worldFrom, Vec worldTo);
    }

    /** Per-player pending two-click coupler selection (expires after {@link #SELECTION_TIMEOUT_TICKS} ticks). */
    public record CouplerSelection(
            UUID trainId,
            UUID carriageId,
            UUID endpointId,
            Cell localCell,
            String dimensionId,
            long selectedTick
    ) {
        public CouplerSelection {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(endpointId, "endpointId");
            Objects.requireNonNull(localCell, "localCell");
            Objects.requireNonNull(dimensionId, "dimensionId");
        }
    }

    /** Complete pure-Java input snapshot supplied by the platform adapter for one moving-carriage interaction. */
    public record InteractRequest(
            UUID playerId,
            String playerDimensionId,
            Vec playerEyeWorld,
            Vec playerLookDirWorld,
            boolean spectator,
            boolean creative,
            boolean mayBuild,
            CarriageInteractionProtocol.InteractMsg msg,
            BlockId mainHandItem,
            BlockId offHandItem,
            int selectedHotbarSlot,
            int heldToolIdentityHash,
            WrenchSessionController.Mode wrenchMode,
            int wrenchSettingValue,
            boolean[] yzSeatOccupied,
            int requestedYzQuadrant,
            List<FreePlaceOccupancyPolicy.SeatSlotState> freePlaceSeatSlots,
            long serverGameTick,
            BlockObstructionChecker obstructionChecker
    ) {
        public InteractRequest {
            wrenchMode = wrenchMode == null ? WrenchSessionController.Mode.HEIGHT : wrenchMode;
            yzSeatOccupied = yzSeatOccupied == null ? null : yzSeatOccupied.clone();
            freePlaceSeatSlots = freePlaceSeatSlots == null ? List.of() : List.copyOf(freePlaceSeatSlots);
        }

        /** Compact constructor for common callers and pure-Java tests. */
        public InteractRequest(
                UUID playerId,
                String playerDimensionId,
                Vec playerEyeWorld,
                boolean spectator,
                boolean creative,
                boolean mayBuild,
                CarriageInteractionProtocol.InteractMsg msg,
                BlockId mainHandItem,
                BlockId offHandItem,
                long serverGameTick) {
            this(playerId, playerDimensionId, playerEyeWorld, null,
                    spectator, creative, mayBuild, msg,
                    mainHandItem, offHandItem, 0, WrenchSessionController.NO_TOOL_IDENTITY,
                    WrenchSessionController.Mode.HEIGHT, BogeyTuning.DEFAULT_HEIGHT,
                    null, -1, List.of(), serverGameTick, null);
        }

        @Override
        public boolean[] yzSeatOccupied() {
            return yzSeatOccupied == null ? null : yzSeatOccupied.clone();
        }
    }

    /** Sealed outcome hierarchy returned by {@link #interact(InteractRequest)} without leaking MC types. */
    public sealed interface InteractOutcome permits
            InteractOutcome.NoOp,
            InteractOutcome.Handled,
            InteractOutcome.MountSeat,
            InteractOutcome.DismountSeat,
            InteractOutcome.BlockStateUpdated,
            InteractOutcome.CouplerAction,
            InteractOutcome.OpenEditor,
            InteractOutcome.SwitchWrenchMode,
            InteractOutcome.BeginWrenchUse,
            InteractOutcome.BogeyWrenchResult,
            InteractOutcome.StickerRemoved {

        boolean handled();

        /** A platform handler already applied the interaction. */
        enum Handled implements InteractOutcome {
            INSTANCE;
            @Override public boolean handled() { return true; }
        }

        /** No state change occurred (either non-interactive pass-through or security/rule rejection). */
        record NoOp(boolean rejected, String reason) implements InteractOutcome {
            public static final NoOp PASS = new NoOp(false, "pass");

            public NoOp {
                reason = reason == null ? "" : reason;
            }

            public static NoOp rejected(String reason) {
                return new NoOp(true, reason);
            }

            @Override
            public boolean handled() {
                return false;
            }
        }

        /** Platform adapter should mount the player into the carriage seat at {@code localSeatPos}. */
        record MountSeat(
                UUID carriageId,
                Cell localCell,
                Vec localSeatPos,
                int seatSlot,
                double eyeHeight,
                boolean detachStandingFirst,
                boolean evictNonPlayer
        ) implements InteractOutcome {
            public MountSeat {
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(localCell, "localCell");
                Objects.requireNonNull(localSeatPos, "localSeatPos");
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Platform adapter should dismount the player cleanly from their own FreePlace seat slot. */
        record DismountSeat(UUID carriageId, Cell localCell, int seatSlot) implements InteractOutcome {
            public DismountSeat {
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(localCell, "localCell");
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** One or more cells in {@link CarriageBlockSpace} were mutated atomically. */
        record BlockStateUpdated(
                UUID carriageId,
                List<Cell> changedCells,
                String soundEventId,
                float soundVolume,
                float soundPitch,
                boolean invalidateColliders,
                TextSpec actionBarMessage,
                boolean consumeBrushDurability,
                boolean brushHandOffhand
        ) implements InteractOutcome {
            public BlockStateUpdated {
                Objects.requireNonNull(carriageId, "carriageId");
                changedCells = changedCells == null ? List.of() : List.copyOf(changedCells);
            }

            public BlockStateUpdated(UUID carriageId, List<Cell> changedCells,
                                     String soundEventId, boolean invalidateColliders) {
                this(carriageId, changedCells, soundEventId, 1.0f, 1.0f, invalidateColliders, null, false, false);
            }

            public BlockStateUpdated(UUID carriageId, List<Cell> changedCells,
                                     String soundEventId, float soundVolume, float soundPitch,
                                     boolean invalidateColliders, TextSpec actionBarMessage) {
                this(carriageId, changedCells, soundEventId, soundVolume, soundPitch,
                        invalidateColliders, actionBarMessage, false, false);
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Result of a coupler interaction (select, deselect, couple, uncouple, cancel, adapter mount/unmount, reject). */
        record CouplerAction(
                UUID carriageId,
                UUID endpointId,
                Kind kind,
                TextSpec actionBarMessage,
                boolean consumeHeldAdapter,
                String refundAdapterItemId,
                List<Cell> changedCells
        ) implements InteractOutcome {
            public enum Kind {
                SELECTED,
                DESELECTED,
                COUPLED,
                UNCOUPLED,
                CANCELLED_APPROACH,
                MOUNTED_ADAPTER,
                UNMOUNTED_ADAPTER,
                REJECTED
            }

            public CouplerAction {
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(endpointId, "endpointId");
                Objects.requireNonNull(kind, "kind");
                refundAdapterItemId = refundAdapterItemId == null ? "" : refundAdapterItemId;
                changedCells = changedCells == null ? List.of() : List.copyOf(changedCells);
            }

            public static CouplerAction rejected(UUID carriageId, UUID endpointId, TextSpec message) {
                return new CouplerAction(carriageId, endpointId, Kind.REJECTED, message, false, "", List.of());
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Platform adapter should open a {@code contentOnly=true} moving-carriage signage editor. */
        record OpenEditor(
                SignageEditorKind editorKind,
                UUID carriageId,
                Cell rootCell,
                Cell clickedCell,
                int slot,
                boolean contentOnly
        ) implements InteractOutcome {
            public OpenEditor {
                Objects.requireNonNull(editorKind, "editorKind");
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(rootCell, "rootCell");
                Objects.requireNonNull(clickedCell, "clickedCell");
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Platform adapter should cycle the Harmony Wrench mode in {@code offhand ? OFF_HAND : MAIN_HAND}. */
        record SwitchWrenchMode(boolean offhand) implements InteractOutcome {
            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Server registered a Harmony Wrench {@link WrenchSessionController.PendingTarget} for a moving bogey. */
        record BeginWrenchUse(
                WrenchSessionController.PendingTarget pendingTarget,
                WrenchProtocol.OpenSliderMsg openSliderMsg
        ) implements InteractOutcome {
            public BeginWrenchUse {
                Objects.requireNonNull(pendingTarget, "pendingTarget");
                Objects.requireNonNull(openSliderMsg, "openSliderMsg");
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Immediate or post-slider bogey wrench mutation result on a running carriage. */
        record BogeyWrenchResult(
                boolean success,
                UUID carriageId,
                Cell ownerCell,
                Cell mountCell,
                WrenchSessionController.Mode mode,
                int value,
                TextSpec actionBarMessage,
                List<Cell> changedCells
        ) implements InteractOutcome {
            public BogeyWrenchResult {
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(mode, "mode");
                changedCells = changedCells == null ? List.of() : List.copyOf(changedCells);
            }

            @Override
            public boolean handled() {
                return true;
            }
        }

        /** Carriage-attached sticker/decal was explicitly removed and its asset lease released. */
        record StickerRemoved(
                UUID carriageId,
                UUID attachmentId,
                Set<String> releasedHashes,
                String soundEventId
        ) implements InteractOutcome {
            public StickerRemoved {
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(attachmentId, "attachmentId");
                releasedHashes = releasedHashes == null ? Set.of() : Set.copyOf(releasedHashes);
            }

            @Override
            public boolean handled() {
                return true;
            }
        }
    }

    // =========================================================================
    // Constructors & Accessors
    // =========================================================================

    public CarriageInteractionEngine(ConsistManager consists) {
        this(consists, null, null, CouplerCatalog.instance(), null, new WrenchSessionController(), null);
    }

    public CarriageInteractionEngine(
            ConsistManager consists,
            TrainSimulationWorld simulationWorld,
            CouplerRegistry couplerRegistry,
            BogeyRegistry bogeyRegistry,
            WrenchSessionController wrenchSessions,
            CustomAssetLifecyclePolicy assetLifecycle) {
        this(consists, simulationWorld, couplerRegistry, CouplerCatalog.instance(),
                bogeyRegistry, wrenchSessions, assetLifecycle);
    }

    public CarriageInteractionEngine(
            ConsistManager consists,
            TrainSimulationWorld simulationWorld,
            CouplerRegistry couplerRegistry,
            CouplerCatalog couplerCatalog,
            BogeyRegistry bogeyRegistry,
            WrenchSessionController wrenchSessions,
            CustomAssetLifecyclePolicy assetLifecycle) {
        this.consists = Objects.requireNonNull(consists, "consists");
        this.simulationWorld = simulationWorld;
        this.couplerRegistry = couplerRegistry;
        this.couplerCatalog = couplerCatalog;
        this.bogeyRegistry = bogeyRegistry;
        this.wrenchSessions = wrenchSessions != null ? wrenchSessions : new WrenchSessionController();
        this.assetLifecycle = assetLifecycle;
    }

    public WrenchSessionController wrenchSessions() {
        return wrenchSessions;
    }

    public Optional<CouplerSelection> activeCouplerSelection(UUID playerId) {
        return playerId == null ? Optional.empty() : Optional.ofNullable(couplerSelections.get(playerId));
    }

    /** Clears all per-player transient state (coupler selections + Harmony Wrench sessions) on disconnect. */
    public void clearPlayerState(UUID playerId) {
        if (playerId == null) return;
        couplerSelections.remove(playerId);
        wrenchSessions.onPlayerDisconnect(playerId);
    }

    /** Clears all transient interaction state on server stop / world unload. */
    public void clearAll() {
        couplerSelections.clear();
        wrenchSessions.onServerStopping();
    }

    // =========================================================================
    // Primary Moving-Carriage Interaction Dispatch
    // =========================================================================

    public InteractOutcome interact(InteractRequest req) {
        return interact(req, null);
    }

    public InteractOutcome interact(InteractRequest req,
            BiPredicate<CarriageBlockSpace, BlockStateData> platformHandler) {
        // 1. Strict request, spectator, dimension, membership, reach, and cell guards
        if (req == null || req.msg() == null || req.playerId() == null
                || req.playerDimensionId() == null || req.playerDimensionId().isBlank()
                || !isFiniteVec(req.playerEyeWorld())) {
            return InteractOutcome.NoOp.rejected("invalid_request");
        }
        if (req.playerLookDirWorld() != null && normalizeFinite(req.playerLookDirWorld()) == null) {
            return InteractOutcome.NoOp.rejected("invalid_look_direction");
        }
        if (req.spectator()) {
            return InteractOutcome.NoOp.rejected("spectator");
        }

        CarriageInteractionProtocol.InteractMsg msg = req.msg();
        ConsistTopology topology = consists.consist(msg.trainId()).orElse(null);
        if (topology == null || !topology.containsCarriage(msg.carriageId())) {
            return InteractOutcome.NoOp.rejected("unknown_carriage");
        }
        if (!topology.isInDimension(req.playerDimensionId())) {
            return InteractOutcome.NoOp.rejected("dimension_mismatch");
        }

        CarriageBlockSpace space = consists.blockSpace(msg.carriageId()).orElse(null);
        CarriageDefinition def = topology.definition(msg.carriageId());
        if (space == null || def == null) {
            return InteractOutcome.NoOp.rejected("missing_carriage_state");
        }

        double maxAllowedReach = MAX_INTERACT_REACH_M + MOVING_REACH_TOLERANCE_M;
        double reach = ConsistPickTarget.distanceToLocalHit(
                space.worldPose(), msg.localHitPoint(), req.playerEyeWorld());
        if (!Double.isFinite(reach) || reach > maxAllowedReach) {
            return InteractOutcome.NoOp.rejected("out_of_reach");
        }

        Cell localCell = msg.localCell();
        BlockStateData state = space.getBlock(localCell);
        if (state == null || state.isAir()) {
            return InteractOutcome.NoOp.rejected("empty_cell");
        }

        // Multi-block ModelWorkbench assemblies (doors/couplers) can protrude many cells away from their anchor cell;
        // enforce eye-to-hitPoint reach above plus bounded anchor-to-hitPoint span instead of single-cell center reach.
        if (BLOCK_MODEL_WORKBENCH.equals(state.blockId())) {
            Vec hitPt = msg.localHitPoint();
            double dx = hitPt.x() - (localCell.x() + 0.5);
            double dy = hitPt.y() - (localCell.y() + 0.5);
            double dz = hitPt.z() - (localCell.z() + 0.5);
            if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)
                    || (dx * dx + dy * dy + dz * dz) > 24.0 * 24.0) {
                return InteractOutcome.NoOp.rejected("out_of_reach");
            }
        } else {
            double cellReach = distanceToCell(space.worldPose(), localCell, req.playerEyeWorld());
            if (!Double.isFinite(cellReach) || cellReach > maxAllowedReach) {
                return InteractOutcome.NoOp.rejected("out_of_reach");
            }
        }

        BlockId activeItem = activeHandItem(req);
        BlockId otherItem = otherHandItem(req);

        // 2. White Brush (hexie:brush) is STRICTLY REMOVE-ONLY — removes matching decals only, never opens editors or mutates panels.
        if (isWhiteBrush(activeItem) || (!msg.offhand() && isEmptyItem(req.mainHandItem()) && isWhiteBrush(req.offHandItem()))) {
            if (!req.mayBuild()) {
                return InteractOutcome.NoOp.rejected("no_build_permission");
            }
            Optional<AttachmentData> decalOpt = findDecalAtClick(space, localCell, msg.hitFace());
            if (decalOpt.isEmpty()) {
                return InteractOutcome.NoOp.rejected("white_brush_locked_on_carriage");
            }
            return removeCarriageSticker(
                    msg.trainId(), msg.carriageId(), decalOpt.get().attachmentId(),
                    req.playerId(), req.playerDimensionId(), req.playerEyeWorld(),
                    req.spectator(), req.mayBuild());
        }

        if (!state.blockId().isHexie() && couplerCatalog != null && couplerCatalog.resolveExternal(state).isPresent()
                && findEndpointAtCell(def, localCell) != null) {
            return handleCouplerInteraction(req, topology, space, def, localCell, state);
        }
        if (platformHandler != null && platformHandler.test(space, state)) {
            return InteractOutcome.Handled.INSTANCE;
        }

        BlockId blockId = state.blockId();

        // 3. Harmony Wrench on bogey supports (all 16 standalone bogeys, addon bogeys, and CRH2A head floor part==17)
        Optional<Boolean> wrenchHand = resolveWrenchHand(req);
        if (wrenchHand.isPresent()) {
            Optional<BogeySupportResolver.ResolvedSupport> bogeySupport =
                    BogeySupportResolver.resolve(space, localCell, bogeyRegistry);
            if (bogeySupport.isPresent()) {
                return handleBogeyWrench(req, topology, space, def, bogeySupport.get(), wrenchHand.get());
            }
        }

        // 4. Carriage25G Pack moving interactions (all 5 blocks verbatim to Carriage25CreateCompat)
        if (BLOCK_C25G_FOLDING_DOOR.equals(blockId)) {
            return handleCarriage25gFoldingDoor(req, space, localCell, state, wrenchHand);
        }
        if (BLOCK_C25G_ENDFACE.equals(blockId)) {
            return handleCarriage25gEndFace(req, topology, space, def, localCell, state, wrenchHand);
        }
        if (BLOCK_C25G_LADDER.equals(blockId)) {
            return handleCarriage25gLadder(req, space, localCell, state, wrenchHand);
        }
        if (BLOCK_C25G_CARPORT_MID.equals(blockId) || BLOCK_C25G_CARPORT_SIDE.equals(blockId)) {
            return handleCarriage25gCarport(req, space, localCell, state, wrenchHand);
        }
        if (BLOCK_C25G_FLOOR.equals(blockId)) {
            return handleCarriage25gFloor(req, space, localCell, state, wrenchHand);
        }

        // 5. SS7D Pack moving interactions (all 4 contraption blocks + SS7D head plate/coupler)
        if (BLOCK_SS7D_CARPORT_MID.equals(blockId)) {
            return handleSs7dCenterCarport(req, space, localCell, state, wrenchHand);
        }
        if (BLOCK_SS7D_CARPORT_SIDE.equals(blockId)) {
            return handleSs7dSideCarport(req, space, localCell, state);
        }
        if (BLOCK_SS7D_FLOOR.equals(blockId)) {
            return handleSs7dFloor(req, space, localCell, state, wrenchHand);
        }
        if (BLOCK_SS7D_DOOR.equals(blockId)) {
            return handleSs7dDoor(req, space, localCell, state, wrenchHand);
        }
        if (BLOCK_SS7D_HEAD.equals(blockId)) {
            return handleSs7dHead(req, topology, space, def, localCell, state);
        }

        // 6. CRH1A Pack moving interactions (door member, door, floor skirt, head cover + Scharfenberg)
        if (BLOCK_CRH1A_PSG_DOOR_MEMBER.equals(blockId)) {
            return handleCrh1aDoorMember(req, space, localCell, state);
        }
        if (BLOCK_CRH1A_PSG_DOOR.equals(blockId)) {
            return handleSimpleDoubleDoor(req, space, localCell, state);
        }
        if (BLOCK_CRH1A_FLOOR.equals(blockId)) {
            return handleCrh1aFloorSkirt(req, space, localCell, state);
        }
        if (BLOCK_CRH1A_HEAD.equals(blockId)) {
            return handleCrh1aHead(req, topology, space, def, localCell, state);
        }

        // 7. CRH2A Pack moving interactions (endface variant/coupler, antenna multi-cell variant, head, doors)
        if (BLOCK_CRH2A_ENDFACE.equals(blockId)) {
            return handleCrh2aEndFace(req, topology, space, def, localCell, state, wrenchHand);
        }
        if (wrenchHand.isPresent()
                && (BLOCK_CRH2A_ANTENNA.equals(blockId) || state.properties().containsKey("alternate"))) {
            return handleVariantPartBlock(req, space, localCell, state, wrenchHand);
        }
        if (BLOCK_CRH2A_HEAD.equals(blockId)) {
            return handleCrh2aHead(req, localCell);
        }
        if (BLOCK_CRH2A_PSG_DOOR.equals(blockId)
                || BLOCK_CRH2A_PSG_DOOR_WIDE.equals(blockId)
                || BLOCK_CRH2A_CAB_DOOR.equals(blockId)) {
            return handleSimpleDoubleDoor(req, space, localCell, state);
        }

        // 8. ModelWorkbench moving couplers, doors & colliders (direct anchorOffset lookup)
        if (BLOCK_MODEL_WORKBENCH.equals(blockId) || BLOCK_MODEL_WORKBENCH_COLLIDER.equals(blockId)) {
            return handleModelWorkbenchInteraction(req, topology, space, def, localCell, state);
        }

        // 9. FreePaint roof Harmony Wrench AC-cutout crown toggle
        if (BLOCK_FREE_PAINT_ROOF.equals(blockId)) {
            return handleFreePaintRoof(req, space, localCell, state, wrenchHand);
        }

        // 10. Standalone & registered couplers (canonical hexie:knuckle / crh2_auto / scharfenberg / crh1a_endface / datapack)
        if (isRegisteredCouplerBlock(state)) {
            return handleCouplerInteraction(req, topology, space, def, localCell, state);
        }

        // 11. Seating (YZ 4-quadrant, RZ, CRH2A driver/cab seat, FreePlace seats) — ALLOWED even when !mayBuild!
        if (BLOCK_SEAT_YZ.equals(blockId) || BLOCK_YZ_SEAT22.equals(blockId)) {
            return handleYzSeat(req, msg.carriageId(), localCell, state);
        }
        if (BLOCK_SEAT_RZ.equals(blockId)) {
            return handleRzSeat(req, msg.carriageId(), localCell);
        }
        if (BLOCK_CRH2A_DRIVER_SEAT.equals(blockId) || BLOCK_CRH2A_CAB_SEAT.equals(blockId)) {
            return handleDriverSeat(req, msg.carriageId(), localCell, state);
        }
        if (BLOCK_FREE_PLACE.equals(blockId) || state.payloadAs(FreePlaceCellData.class).isPresent()) {
            InteractOutcome fpOutcome = handleFreePlaceSeat(req, msg.carriageId(), localCell, state);
            if (fpOutcome != null) {
                return fpOutcome;
            }
        }

        // 12. Moving-carriage signage & electronic passenger display editors (contentOnly=true)
        InteractOutcome signageOutcome = handleMovingSignage(req, space, localCell, state, wrenchHand, activeItem, otherItem);
        if (signageOutcome != null) {
            return signageOutcome;
        }

        // 13. Standard doors, windows, Series25/CR200J endfaces, ladders, pantograph, 25Z level window
        // With native block dispatch available, never infer a foreign block's behavior from its property names.
        if (platformHandler != null && !blockId.isHexie()) return InteractOutcome.NoOp.PASS;
        return handleStandardCarbodySwitches(req, space, localCell, state, activeItem);
    }

    // =========================================================================
    // Post-Slider Authoritative Harmony Wrench Callbacks & Sticker Removal
    // =========================================================================

    /**
     * Authoritatively applies a confirmed/released floor height ({@code 10..30}) to an entire running
     * carriage across both {@link TrainSimulationWorld} (when attached) and {@link ConsistManager}
     * plus all typed bogey/CRH2A-head cell payloads.
     */
    public InteractOutcome.BogeyWrenchResult applyCarriageFloorHeight(UUID trainId, UUID carriageId, int floorHeight) {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(carriageId, "carriageId");
        if (!BogeyTuning.validHeight(floorHeight)) {
            throw new IllegalArgumentException("Floor height must be between 10 and 30: " + floorHeight);
        }
        ConsistTopology topo = consists.consist(trainId).orElse(null);
        CarriageBlockSpace space = consists.blockSpace(carriageId).orElse(null);
        if (topo == null || !topo.containsCarriage(carriageId) || space == null) {
            return new InteractOutcome.BogeyWrenchResult(false, carriageId, null, null,
                    WrenchSessionController.Mode.HEIGHT, floorHeight, null, List.of());
        }
        List<BogeySupportResolver.ResolvedSupport> supports =
                BogeySupportResolver.enumerateSupports(space, bogeyRegistry);
        if (simulationWorld != null && simulationWorld.runtimeState(trainId).isPresent()) {
            simulationWorld.setCarriageFloorHeight(trainId, carriageId, floorHeight);
        } else {
            consists.setCarriageFloorHeight(trainId, carriageId, floorHeight);
        }
        List<Cell> changed = new ArrayList<>(supports.size());
        for (BogeySupportResolver.ResolvedSupport s : supports) {
            changed.add(s.ownerCell());
        }
        Cell primaryOwner = supports.isEmpty() ? null : supports.get(0).ownerCell();
        Cell primaryMount = supports.isEmpty() ? null : supports.get(0).mountCell();
        return new InteractOutcome.BogeyWrenchResult(
                true, carriageId, primaryOwner, primaryMount,
                WrenchSessionController.Mode.HEIGHT, floorHeight,
                WrenchSessionController.appliedMessage(WrenchSessionController.Mode.HEIGHT, floorHeight),
                changed);
    }

    /**
     * Authoritatively applies a confirmed/released longitudinal offset ({@code -8..+8}) to one bogey
     * mount on a running carriage, rolling back cleanly with {@link WrenchSessionController#LONGITUDINAL_FAILED_MESSAGE}
     * if shifting would break an active coupling.
     */
    public InteractOutcome.BogeyWrenchResult applyCarriageBogeyLongitudinal(
            UUID trainId, UUID carriageId, Cell mountCell, int newLongitudinal) {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(carriageId, "carriageId");
        Objects.requireNonNull(mountCell, "mountCell");
        if (!BogeyTuning.validLongitudinal(newLongitudinal)) {
            throw new IllegalArgumentException("Bogey offset must be -8..8: " + newLongitudinal);
        }
        ConsistTopology topo = consists.consist(trainId).orElse(null);
        CarriageBlockSpace space = consists.blockSpace(carriageId).orElse(null);
        CarriageDefinition def = topo == null ? null : topo.definition(carriageId);
        if (topo == null || space == null || def == null) {
            return new InteractOutcome.BogeyWrenchResult(false, carriageId, null, mountCell,
                    WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal,
                    WrenchSessionController.LONGITUDINAL_FAILED_MESSAGE, List.of());
        }
        Optional<BogeySupportResolver.ResolvedSupport> supportOpt =
                BogeySupportResolver.resolve(space, mountCell, bogeyRegistry);
        Optional<BogeySupportResolver.OwnedBogeyMount> ownedOpt =
                BogeySupportResolver.resolveCarriageMount(def, space, mountCell, bogeyRegistry);
        if (supportOpt.isEmpty() || ownedOpt.isEmpty()) {
            return new InteractOutcome.BogeyWrenchResult(false, carriageId, null, mountCell,
                    WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal,
                    WrenchSessionController.LONGITUDINAL_FAILED_MESSAGE, List.of());
        }
        BogeySupportResolver.ResolvedSupport support = supportOpt.get();
        BogeySupportResolver.OwnedBogeyMount owned = ownedOpt.get();
        int oldLong = support.bogeyData().longitudinal();
        if (oldLong == newLongitudinal) {
            return new InteractOutcome.BogeyWrenchResult(true, carriageId, support.ownerCell(), support.mountCell(),
                    WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal,
                    WrenchSessionController.appliedMessage(WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal),
                    List.of());
        }

        Point3 delta = BogeySupportResolver.longitudinalDelta(support.xAxis(), oldLong, newLongitudinal);
        try {
            if (simulationWorld != null && simulationWorld.runtimeState(trainId).isPresent()) {
                boolean shifted = simulationWorld.shiftCarriageBogeyMount(
                        trainId, carriageId, owned.bogeyIndex(), delta);
                if (!shifted) {
                    return new InteractOutcome.BogeyWrenchResult(false, carriageId, support.ownerCell(),
                            support.mountCell(), WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal,
                            WrenchSessionController.LONGITUDINAL_FAILED_MESSAGE, List.of());
                }
            } else {
                consists.updateCarriageDefinition(carriageId,
                        def.withShiftedBogeyMount(owned.bogeyIndex(), delta));
            }
        } catch (RuntimeException ex) {
            return new InteractOutcome.BogeyWrenchResult(false, carriageId, support.ownerCell(),
                    support.mountCell(), WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal,
                    WrenchSessionController.LONGITUDINAL_FAILED_MESSAGE, List.of());
        }

        BogeySupportResolver.writeLongitudinal(space, support, newLongitudinal);
        return new InteractOutcome.BogeyWrenchResult(
                true, carriageId, support.ownerCell(), support.mountCell(),
                WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal,
                WrenchSessionController.appliedMessage(WrenchSessionController.Mode.LONGITUDINAL, newLongitudinal),
                List.of(support.ownerCell()));
    }

    /**
     * Explicitly removes a carriage-attached sticker/decal attachment and releases its asset lease via
     * {@link CustomAssetLifecyclePolicy#releaseOwner(CustomAssetLifecyclePolicy.OwnerKey)} (never called on chunk unload).
     */
    public InteractOutcome removeCarriageSticker(
            UUID trainId,
            UUID carriageId,
            UUID attachmentId,
            UUID playerId,
            String playerDimensionId,
            boolean spectator,
            boolean mayBuild) {
        return removeCarriageStickerInternal(
                trainId, carriageId, attachmentId, playerId, playerDimensionId,
                null, false, spectator, mayBuild);
    }

    /**
     * Reach-validated entry point for removing a carriage-attached sticker/decal attachment and releasing its
     * asset lease via {@link CustomAssetLifecyclePolicy#releaseOwner(CustomAssetLifecyclePolicy.OwnerKey)}.
     */
    public InteractOutcome removeCarriageSticker(
            UUID trainId,
            UUID carriageId,
            UUID attachmentId,
            UUID playerId,
            String playerDimensionId,
            Vec playerEyeWorld,
            boolean spectator,
            boolean mayBuild) {
        return removeCarriageStickerInternal(
                trainId, carriageId, attachmentId, playerId, playerDimensionId,
                playerEyeWorld, true, spectator, mayBuild);
    }

    private InteractOutcome removeCarriageStickerInternal(
            UUID trainId,
            UUID carriageId,
            UUID attachmentId,
            UUID playerId,
            String playerDimensionId,
            Vec playerEyeWorld,
            boolean validateReach,
            boolean spectator,
            boolean mayBuild) {
        if (trainId == null || carriageId == null || attachmentId == null || playerId == null
                || playerDimensionId == null || playerDimensionId.isBlank()
                || (validateReach && !isFiniteVec(playerEyeWorld))) {
            return InteractOutcome.NoOp.rejected("invalid_request");
        }
        if (spectator || !mayBuild) {
            return InteractOutcome.NoOp.rejected(spectator ? "spectator" : "no_build_permission");
        }
        ConsistTopology topology = consists.consist(trainId).orElse(null);
        if (topology == null || !topology.containsCarriage(carriageId)) {
            return InteractOutcome.NoOp.rejected("unknown_carriage");
        }
        if (!topology.isInDimension(playerDimensionId)) {
            return InteractOutcome.NoOp.rejected("dimension_mismatch");
        }
        CarriageBlockSpace space = consists.blockSpace(carriageId).orElse(null);
        if (space == null) {
            return InteractOutcome.NoOp.rejected("missing_carriage_state");
        }
        Optional<AttachmentData> attOpt = space.attachment(attachmentId);
        if (attOpt.isEmpty()) {
            return InteractOutcome.NoOp.rejected("unknown_attachment");
        }
        AttachmentData att = attOpt.get();
        if (!AttachmentData.KIND_STICKER.equals(att.kind())
                && !(att.payload() instanceof StickerAttachmentPayload)) {
            return InteractOutcome.NoOp.rejected("not_a_sticker_attachment");
        }
        if (validateReach) {
            double reach = stickerReachDistance(space, att, playerEyeWorld);
            if (!Double.isFinite(reach) || reach > MAX_INTERACT_REACH_M) {
                return InteractOutcome.NoOp.rejected("out_of_reach");
            }
        }
        if (!space.removeAttachment(attachmentId)) {
            return InteractOutcome.NoOp.rejected("remove_failed");
        }
        Set<String> released = Set.of();
        if (assetLifecycle != null && !assetLifecycle.isClosed()) {
            released = assetLifecycle.releaseOwner(
                    new CustomAssetLifecyclePolicy.CarriageSticker(carriageId, attachmentId));
        }
        return new InteractOutcome.StickerRemoved(carriageId, attachmentId, released, null);
    }

    // =========================================================================
    // Harmony Wrench Bogey Handler
    // =========================================================================

    private InteractOutcome handleBogeyWrench(
            InteractRequest req,
            ConsistTopology topology,
            CarriageBlockSpace space,
            CarriageDefinition def,
            BogeySupportResolver.ResolvedSupport support,
            boolean wrenchOffhand) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (req.msg().sneaking()) {
            return new InteractOutcome.SwitchWrenchMode(wrenchOffhand);
        }
        UUID trainId = topology.trainId();
        UUID carriageId = req.msg().carriageId();

        if (req.wrenchMode() == WrenchSessionController.Mode.REVERSE) {
            Optional<BogeySupportResolver.OwnedBogeyMount> ownedOpt =
                    BogeySupportResolver.resolveCarriageMount(def, space, support.mountCell(), bogeyRegistry);
            if (ownedOpt.isEmpty()) {
                return InteractOutcome.NoOp.rejected("unknown_bogey_mount");
            }
            boolean nextReversed = !support.bogeyData().reversed();
            BogeySupportResolver.writeReversed(space, support, nextReversed);
            if (simulationWorld != null && simulationWorld.runtimeState(trainId).isPresent()) {
                simulationWorld.setCarriageBogeyReversed(trainId, carriageId, ownedOpt.get().bogeyIndex(), nextReversed);
            } else {
                consists.updateCarriageDefinition(carriageId,
                        def.withBogeyReversed(ownedOpt.get().bogeyIndex(), nextReversed));
            }
            return new InteractOutcome.BogeyWrenchResult(
                    true, carriageId, support.ownerCell(), support.mountCell(),
                    WrenchSessionController.Mode.REVERSE, nextReversed ? 1 : 0,
                    WrenchSessionController.appliedMessage(WrenchSessionController.Mode.REVERSE, 0),
                    List.of(support.ownerCell()));
        }

        WrenchSessionController.Mode sliderMode =
                req.wrenchMode() == WrenchSessionController.Mode.LONGITUDINAL
                        ? WrenchSessionController.Mode.LONGITUDINAL
                        : WrenchSessionController.Mode.HEIGHT;
        int initialValue = sliderMode == WrenchSessionController.Mode.HEIGHT
                ? def.floorHeight()
                : support.bogeyData().longitudinal();
        int slot = wrenchOffhand ? WrenchSessionController.SLOT_OFFHAND : req.selectedHotbarSlot();
        WrenchSessionController.PendingTarget target = new WrenchSessionController.PendingTarget(
                wrenchOffhand,
                slot,
                req.heldToolIdentityHash(),
                topology.dimensionId(),
                carriageId,
                support.mountCell(),
                new WrenchSessionController.Slider(sliderMode, initialValue),
                false);
        wrenchSessions.beginPending(req.playerId(), target);
        return new InteractOutcome.BeginWrenchUse(target, WrenchSessionController.createOpenSliderPacket(target));
    }

    // =========================================================================
    // Carriage25G Pack Handlers (Carriage25CreateCompat 1:1)
    // =========================================================================

    private InteractOutcome handleCarriage25gFoldingDoor(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        DoorPair pair = resolveMatchingDoorPair(space, localCell, state, true);
        if (pair == null) {
            return InteractOutcome.NoOp.PASS;
        }
        if (wrenchHand.isPresent()) {
            if (req.msg().sneaking()) {
                return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
            }
            if (!CarbodyPartSwitches.mirrorDoorHinge(space, pair.lowerCell())) {
                return InteractOutcome.NoOp.PASS;
            }
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(pair.lowerCell(), pair.upperCell()), null, true);
        }
        if (req.msg().offhand() || req.msg().sneaking()) {
            return InteractOutcome.NoOp.PASS;
        }
        if (!CarbodyPartSwitches.toggleDoor(space, pair.lowerCell())) {
            return InteractOutcome.NoOp.PASS;
        }
        return new InteractOutcome.BlockStateUpdated(
                req.msg().carriageId(),
                List.of(pair.lowerCell(), pair.upperCell()),
                null,
                true);
    }

    private InteractOutcome handleCarriage25gEndFace(
            InteractRequest req,
            ConsistTopology topology,
            CarriageBlockSpace space,
            CarriageDefinition def,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand) {
        // 1. ColoredBrush (non-sneaking) -> 25G end-face markings editor (strictly ColoredBrush!)
        Optional<Boolean> brushHand = resolveColoredBrushHand(req);
        if (brushHand.isPresent() && !req.msg().sneaking()) {
            if (!req.mayBuild()) {
                return InteractOutcome.NoOp.rejected("no_build_permission");
            }
            return new InteractOutcome.OpenEditor(
                    SignageEditorKind.END_FACE_25G, req.msg().carriageId(), localCell, localCell, 0, true);
        }

        // 2. Harmony Wrench -> switch mode (sneaking) or cycle ac <-> no_ac variant
        if (wrenchHand.isPresent()) {
            if (!req.mayBuild()) {
                return InteractOutcome.NoOp.rejected("no_build_permission");
            }
            if (req.msg().sneaking()) {
                return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
            }
            String cur = state.propertyOrDefault("variant", "ac");
            String next = "ac".equals(cur) ? "no_ac" : "ac";
            space.setBlock(localCell, state.withProperty("variant", next));
            updateEndpointVariantVisual(topology.trainId(), req.msg().carriageId(), def, localCell, next);
            TextSpec msg = TextSpec.translatable(
                    "block.hexie.carriage25g_endface_dc600.variant.changed",
                    TextSpec.translatable("block.hexie.carriage25g_endface_dc600.variant." + next));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, 1.0f, 1.0f, true, msg);
        }

        // 3. Dispatch on client-supplied PickSubPart (door vs coupler/adapter), falling back to PackHeadGeometryCatalog only for DEFAULT
        PickSubPart subPart = req.msg().subPart();
        boolean holdingAdapter = resolveAdapter(activeHandItem(req)).isPresent();
        boolean doorOpen = state.booleanProperty("open", false);

        if (subPart == PickSubPart.COUPLER_HEAD || subPart == PickSubPart.COUPLER_ADAPTER) {
            return handleCouplerInteraction(req, topology, space, def, localCell, state);
        }

        if (subPart == PickSubPart.ENDFACE_DOOR) {
            if (!holdingAdapter && !req.msg().offhand() && !req.msg().sneaking()) {
                if (!req.mayBuild()) {
                    return InteractOutcome.NoOp.rejected("no_build_permission");
                }
                boolean nextOpen = !doorOpen;
                space.setBlock(localCell, state.withProperty("open", Boolean.toString(nextOpen)));
                return new InteractOutcome.BlockStateUpdated(
                        req.msg().carriageId(),
                        List.of(localCell),
                        null,
                        true);
            }
            return InteractOutcome.NoOp.PASS;
        }

        CouplingEndpoint ep = findEndpointAtCell(def, localCell);
        boolean hasAdapter = ep != null && ep.adapter() != null;
        Face facing = horizontalFacingOrDefault(state, Face.NORTH);

        LocalSegment seg = blockLocalSegment(space.worldPose(), req, localCell);
        Optional<PackHeadGeometryCatalog.RayHit> pickOpt =
                PackHeadGeometryCatalog.pickCarriage25gEndFace(facing, doorOpen, hasAdapter, seg.from(), seg.to());

        boolean doorHit;
        boolean wallHit;
        if (pickOpt.isPresent()) {
            String tag = pickOpt.get().partTag();
            doorHit = PackHeadGeometryCatalog.TAG_DOOR.equals(tag);
            wallHit = PackHeadGeometryCatalog.TAG_WALL.equals(tag);
        } else {
            doorHit = !holdingAdapter && (seg.hit().y() >= 0.98);
            wallHit = false;
        }

        if (!holdingAdapter && !req.msg().offhand() && !req.msg().sneaking() && doorHit) {
            if (!req.mayBuild()) {
                return InteractOutcome.NoOp.rejected("no_build_permission");
            }
            boolean nextOpen = !doorOpen;
            space.setBlock(localCell, state.withProperty("open", Boolean.toString(nextOpen)));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(),
                    List.of(localCell),
                    nextOpen ? SOUND_IRON_DOOR_OPEN : SOUND_IRON_DOOR_CLOSE,
                    true);
        }

        if (wallHit && !holdingAdapter) {
            return InteractOutcome.NoOp.PASS;
        }

        return handleCouplerInteraction(req, topology, space, def, localCell, state);
    }

    private InteractOutcome handleCarriage25gLadder(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (wrenchHand.isPresent()) {
            if (req.msg().sneaking()) {
                return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
            }
            String nextHinge = "left".equals(state.propertyOrDefault("hinge", "left")) ? "right" : "left";
            space.setBlock(localCell, state.withProperty("hinge", nextHinge));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, true);
        }
        if (req.msg().offhand() || req.msg().sneaking()) {
            return InteractOutcome.NoOp.PASS;
        }
        boolean nextOpen = !state.booleanProperty("open", false);
        space.setBlock(localCell, state.withProperty("open", Boolean.toString(nextOpen)));
        return new InteractOutcome.BlockStateUpdated(
                req.msg().carriageId(),
                List.of(localCell),
                nextOpen ? SOUND_IRON_TRAPDOOR_OPEN : SOUND_IRON_TRAPDOOR_CLOSE,
                true);
    }

    private InteractOutcome handleCarriage25gCarport(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (wrenchHand.isPresent()) {
            if (req.msg().sneaking()) {
                return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
            }
            boolean nextOpen = !state.booleanProperty("open", false);
            space.setBlock(localCell, state.withProperty("open", Boolean.toString(nextOpen)));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, true);
        }
        if (!req.msg().offhand() && isBothHandsEmpty(req)) {
            String nextHinge = "left".equals(state.propertyOrDefault("hinge", "left")) ? "right" : "left";
            space.setBlock(localCell, state.withProperty("hinge", nextHinge));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, true);
        }
        return InteractOutcome.NoOp.PASS;
    }

    private InteractOutcome handleCarriage25gFloor(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (wrenchHand.isPresent()) {
            if (req.msg().sneaking()) {
                return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
            }
            Face facing = horizontalFacingOrDefault(state, Face.NORTH);
            Face hitFace = req.msg().hitFace();
            BlockStateData nextState;
            if (hitFace == facing) {
                boolean next = !state.booleanProperty("side_beam_left", false);
                nextState = state.withProperty("side_beam_left", Boolean.toString(next));
            } else if (hitFace == facing.opposite()) {
                boolean next = !state.booleanProperty("side_beam_right", false);
                nextState = state.withProperty("side_beam_right", Boolean.toString(next));
            } else if (hitFace == Face.UP || hitFace == Face.DOWN) {
                int nextEq = (state.intProperty("equipment", 0) + 1) % 5;
                nextState = state.withProperty("equipment", Integer.toString(nextEq));
            } else {
                return InteractOutcome.NoOp.PASS;
            }
            space.setBlock(localCell, nextState);
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, true);
        }
        if (!req.msg().offhand() && isEmptyItem(req.mainHandItem())) {
            int eq = state.intProperty("equipment", 0);
            if (eq == 0) {
                return InteractOutcome.NoOp.PASS;
            }
            int nextRot = (state.intProperty("equipment_rotation", 0) + 1) % 4;
            space.setBlock(localCell, state.withProperty("equipment_rotation", Integer.toString(nextRot)));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, true);
        }
        return InteractOutcome.NoOp.PASS;
    }

    // =========================================================================
    // SS7D Pack Handlers (SS7D*Interaction & LocoBlockInteract 1:1)
    // =========================================================================

    private InteractOutcome handleSs7dCenterCarport(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (wrenchHand.isPresent()) {
            if (req.msg().sneaking()) {
                return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
            }
            String cur = state.propertyOrDefault("appearance", "plain");
            String next = cycleValue(SS7D_CENTER_CARPORT_APPEARANCES, cur);
            space.setBlock(localCell, state.withProperty("appearance", next));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, true);
        }
        if (!req.msg().offhand() && isBothHandsEmpty(req)) {
            String nextHinge = "left".equals(state.propertyOrDefault("hinge", "left")) ? "right" : "left";
            space.setBlock(localCell, state.withProperty("hinge", nextHinge));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, true);
        }
        return InteractOutcome.NoOp.PASS;
    }

    private InteractOutcome handleSs7dSideCarport(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        Optional<Boolean> brushHand = resolveColoredBrushHand(req);
        if (brushHand.isPresent()) {
            boolean nextOpen = !state.booleanProperty("open", false);
            space.setBlock(localCell, state.withProperty("open", Boolean.toString(nextOpen)));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null,
                    1.0f, 1.0f, true, null, !req.creative(), brushHand.get());
        }
        if (!req.msg().offhand() && isBothHandsEmpty(req)) {
            String nextHinge = "left".equals(state.propertyOrDefault("hinge", "left")) ? "right" : "left";
            space.setBlock(localCell, state.withProperty("hinge", nextHinge));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, true);
        }
        return InteractOutcome.NoOp.PASS;
    }

    private InteractOutcome handleSs7dFloor(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (wrenchHand.isPresent()) {
            if (req.msg().sneaking()) {
                return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
            }
            int nextEq = (state.intProperty("equipment", 0) + 1) % 5;
            space.setBlock(localCell, state.withProperty("equipment", Integer.toString(nextEq)));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, true);
        }
        return InteractOutcome.NoOp.PASS;
    }

    private InteractOutcome handleSs7dDoor(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        DoorPair pair = resolveMatchingDoorPair(space, localCell, state, true);
        if (pair == null) {
            return InteractOutcome.NoOp.PASS;
        }
        if (wrenchHand.isPresent()) {
            if (req.msg().sneaking()) {
                return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
            }
            if (!CarbodyPartSwitches.mirrorDoorHinge(space, pair.lowerCell())) {
                return InteractOutcome.NoOp.PASS;
            }
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(pair.lowerCell(), pair.upperCell()), null, true);
        }
        if (!CarbodyPartSwitches.toggleDoor(space, pair.lowerCell())) {
            return InteractOutcome.NoOp.PASS;
        }
        return new InteractOutcome.BlockStateUpdated(
                req.msg().carriageId(),
                List.of(pair.lowerCell(), pair.upperCell()),
                null,
                true);
    }

    private InteractOutcome handleSs7dHead(
            InteractRequest req,
            ConsistTopology topology,
            CarriageBlockSpace space,
            CarriageDefinition def,
            Cell localCell,
            BlockStateData state) {
        PickSubPart subPart = req.msg().subPart();
        if (subPart == PickSubPart.COUPLER_HEAD || subPart == PickSubPart.COUPLER_ADAPTER) {
            return handleCouplerInteraction(req, topology, space, def, localCell, state);
        }
        Face facing = horizontalFacingOrDefault(state, Face.NORTH);
        HeadCellData.Ss7dHead headData = state.payloadAs(HeadCellData.Ss7dHead.class)
                .orElse(HeadCellData.Ss7dHead.DEFAULT);
        LocalSegment seg = blockLocalSegment(space.worldPose(), req, localCell);
        Optional<PackHeadGeometryCatalog.RayHit> pickOpt =
                PackHeadGeometryCatalog.pickSs7dHead(facing, headData.hasSidePlates(), seg.from(), seg.to());

        SignageTool activeTool = SignageTool.fromItemId(activeHandItem(req));
        SignageTool otherTool = SignageTool.fromItemId(otherHandItem(req));

        if (pickOpt.isPresent()) {
            String tag = pickOpt.get().partTag();
            if (PackHeadGeometryCatalog.TAG_NUMBER_PLATE.equals(tag)) {
                if (SignageToolService.canOpenEditor(SignageEditorKind.SS7D_NUMBER, activeTool, otherTool,
                        req.msg().sneaking(), true, req.mayBuild(), req.spectator(), false)) {
                    return new InteractOutcome.OpenEditor(
                            SignageEditorKind.SS7D_NUMBER, req.msg().carriageId(), localCell, localCell, 0, true);
                }
                return InteractOutcome.NoOp.PASS;
            }
            if (PackHeadGeometryCatalog.TAG_COUPLER_HEAD.equals(tag)) {
                return handleCouplerInteraction(req, topology, space, def, localCell, state);
            }
            return InteractOutcome.NoOp.PASS;
        }

        // Direct-cell fallback when ray misses narrow sub-meshes (still enforces ColoredBrush-only for plate)
        if (SignageToolService.canOpenEditor(SignageEditorKind.SS7D_NUMBER, activeTool, otherTool,
                req.msg().sneaking(), true, req.mayBuild(), req.spectator(), false)) {
            return new InteractOutcome.OpenEditor(
                    SignageEditorKind.SS7D_NUMBER, req.msg().carriageId(), localCell, localCell, 0, true);
        }
        if (findEndpointAtCell(def, localCell) != null) {
            return handleCouplerInteraction(req, topology, space, def, localCell, state);
        }
        return InteractOutcome.NoOp.PASS;
    }

    // =========================================================================
    // CRH1A Pack Handlers (CRH1DoorMember, FloorSkirt, CRH1Head 1:1)
    // =========================================================================

    private InteractOutcome handleCrh1aDoorMember(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state) {
        Cell rootCell = resolveOwnerRoot(space, localCell, state);
        BlockStateData rootState = space.getBlock(rootCell);
        if (!BLOCK_CRH1A_PSG_DOOR.equals(rootState.blockId())) {
            return InteractOutcome.NoOp.PASS;
        }
        return handleSimpleDoubleDoor(req, space, rootCell, rootState);
    }

    private InteractOutcome handleCrh1aFloorSkirt(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state) {
        if (!isHarmonyWrench(activeHandItem(req))) {
            return InteractOutcome.NoOp.PASS;
        }
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (state.intProperty("part", 0) != 0) {
            return InteractOutcome.NoOp.PASS;
        }
        if (req.msg().sneaking()) {
            return new InteractOutcome.SwitchWrenchMode(req.msg().offhand());
        }
        Face facing = horizontalFacingOrDefault(state, Face.NORTH);
        Face hitFace = req.msg().hitFace();
        if (req.playerLookDirWorld() != null) {
            LocalSegment seg = blockLocalSegment(space.worldPose(), req, localCell);
            hitFace = raycastBoxesHitFace(seg.from(), seg.to(), PackShapeCatalog.jsonPartShape("crh1a_floor", facing));
            if (hitFace == null) {
                return InteractOutcome.NoOp.PASS;
            }
        }
        String key;
        if (hitFace == rotateCcw(facing)) {
            key = "bogey_skirt";
        } else if (hitFace == rotateCw(facing)) {
            key = "bogey_skirt_right";
        } else {
            return InteractOutcome.NoOp.PASS;
        }
        boolean next = !state.booleanProperty(key, false);
        space.setBlock(localCell, state.withProperty(key, Boolean.toString(next)));
        return new InteractOutcome.BlockStateUpdated(
                req.msg().carriageId(), List.of(localCell), null, true);
    }

    private static Face raycastBoxesHitFace(Vec from, Vec to, List<AABB> boxes) {
        double dx = to.x() - from.x(), dy = to.y() - from.y(), dz = to.z() - from.z();
        double bestT = Double.POSITIVE_INFINITY;
        Face bestFace = null;
        for (AABB b : boxes) {
            double tMin = 0.0, tMax = 1.0;
            Face enter = null;
            for (int axis = 0; axis < 3; axis++) {
                double f = axis == 0 ? from.x() : (axis == 1 ? from.y() : from.z());
                double d = axis == 0 ? dx : (axis == 1 ? dy : dz);
                double lo = axis == 0 ? b.minX() : (axis == 1 ? b.minY() : b.minZ());
                double hi = axis == 0 ? b.maxX() : (axis == 1 ? b.maxY() : b.maxZ());
                if (Math.abs(d) < 1e-12) {
                    if (f < lo || f > hi) { tMin = 2.0; break; }
                } else {
                    double inv = 1.0 / d;
                    double t0 = (d > 0 ? lo - f : hi - f) * inv, t1 = (d > 0 ? hi - f : lo - f) * inv;
                    Face f0 = axis == 0 ? (d > 0 ? Face.WEST : Face.EAST) : (axis == 1 ? (d > 0 ? Face.DOWN : Face.UP) : (d > 0 ? Face.NORTH : Face.SOUTH));
                    if (t0 > tMin || (enter == null && t0 >= -1e-9)) { tMin = Math.max(0.0, t0); enter = f0; }
                    if (t1 < tMax) tMax = t1;
                    if (tMin > tMax) break;
                }
            }
            if (tMin <= tMax && enter != null && tMin < bestT) { bestT = tMin; bestFace = enter; }
        }
        return bestFace;
    }

    private InteractOutcome handleCrh1aHead(
            InteractRequest req,
            ConsistTopology topology,
            CarriageBlockSpace space,
            CarriageDefinition def,
            Cell localCell,
            BlockStateData state) {
        PickSubPart subPart = req.msg().subPart();
        Face facing = horizontalFacingOrDefault(state, Face.NORTH);
        boolean open = state.booleanProperty("open", false);
        HeadCellData.Crh1Head crh1 = state.payloadAs(HeadCellData.Crh1Head.class)
                .orElse(HeadCellData.Crh1Head.DEFAULT);

        boolean hitCoupler;
        if (subPart == PickSubPart.COUPLER_HEAD || subPart == PickSubPart.COUPLER_ADAPTER) {
            hitCoupler = true;
        } else if (subPart == PickSubPart.COUPLER_COVER) {
            hitCoupler = false;
        } else {
            float progress = crh1.progress(open, req.serverGameTick());
            LocalSegment seg = blockLocalSegment(space.worldPose(), req, localCell);
            Optional<PackHeadGeometryCatalog.RayHit> pickOpt =
                    PackHeadGeometryCatalog.pickCrh1aHead(facing, progress, seg.from(), seg.to());

            if (pickOpt.isPresent()) {
                String tag = pickOpt.get().partTag();
                if (PackHeadGeometryCatalog.TAG_COUPLER_HEAD.equals(tag)) {
                    hitCoupler = true;
                } else if (PackHeadGeometryCatalog.TAG_COVER.equals(tag)) {
                    hitCoupler = false;
                } else {
                    return InteractOutcome.NoOp.PASS;
                }
            } else {
                // Headless / direct-cell fallback when JSON geometry is absent or click hits root cell:
                // closed cover always toggles cover; extended coupler routes to coupler when hit in lower nose band.
                hitCoupler = open && !req.msg().sneaking() && seg.hit().y() < 0.95;
            }
        }

        if (hitCoupler) {
            return handleCouplerInteraction(req, topology, space, def, localCell, state);
        }

        // Nose cover toggle (requires mayBuild; closing an open nose MUST release active coupling first!)
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (open) {
            releaseEndpointOnStateClose(topology.trainId(), def, localCell);
        }
        boolean nextOpen = !open;
        HeadCellData.Crh1Head nextData = crh1.beginAnimation(open, req.serverGameTick());
        space.setBlock(localCell, state.withProperty("open", Boolean.toString(nextOpen)).withPayload(nextData));
        return new InteractOutcome.BlockStateUpdated(
                req.msg().carriageId(),
                List.of(localCell),
                null,
                true);
    }

    // =========================================================================
    // CRH2A Pack Handlers (EndFace Variant, Antenna Variant, Head Number)
    // =========================================================================

    private InteractOutcome handleCrh2aEndFace(
            InteractRequest req,
            ConsistTopology topology,
            CarriageBlockSpace space,
            CarriageDefinition def,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand) {
        if (wrenchHand.isPresent()) {
            if (!req.mayBuild()) {
                return InteractOutcome.NoOp.rejected("no_build_permission");
            }
            if (req.msg().sneaking()) {
                return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
            }
            if (findEndpointAtCell(def, localCell) == null) {
                return InteractOutcome.NoOp.PASS;
            }
            String cur = state.propertyOrDefault("variant", "original");
            String next = cycleValue(CRH2A_ENDFACE_VARIANTS, cur);
            space.setBlock(localCell, state.withProperty("variant", next));
            updateEndpointVariantVisual(topology.trainId(), req.msg().carriageId(), def, localCell, next);
            TextSpec msg = TextSpec.translatable(
                    "block.hexie.crh2a_endface.variant.changed",
                    TextSpec.translatable("block.hexie.crh2a_endface.variant." + next));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, 1.0f, 1.0f, true, msg);
        }
        return handleCouplerInteraction(req, topology, space, def, localCell, state);
    }

    private InteractOutcome handleVariantPartBlock(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand) {
        if (wrenchHand.isEmpty()) {
            return InteractOutcome.NoOp.PASS;
        }
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (req.msg().sneaking()) {
            return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
        }
        Face facing = horizontalFacingOrDefault(state, Face.NORTH);
        boolean right = "right".equals(state.propertyOrDefault("hinge", "left"));

        PartCellLayoutCatalog.PartLayout layout = PartCellLayoutCatalog.load(state.blockId().path());
        int clickedPart = state.intProperty("part", 0);
        if (clickedPart < 0 || clickedPart >= layout.partCount()) {
            return InteractOutcome.NoOp.PASS;
        }
        Cell clickedOffset = layout.offset(clickedPart, facing, right);
        Cell rootCell = new Cell(
                localCell.x() - clickedOffset.x(),
                localCell.y() - clickedOffset.y(),
                localCell.z() - clickedOffset.z());
        BlockStateData rootState = space.getBlock(rootCell);
        if (rootState.isAir()
                || !rootState.blockId().equals(state.blockId())
                || horizontalFacingOrDefault(rootState, null) != facing
                || "right".equals(rootState.propertyOrDefault("hinge", "left")) != right
                || rootState.intProperty("part", -1) != 0) {
            return InteractOutcome.NoOp.PASS;
        }
        String expectedAlt = rootState.properties().get("alternate");
        String curAlt = expectedAlt != null ? expectedAlt : "false";
        String nextAlt = cycleValue(CRH2A_ANTENNA_ALTERNATES, curAlt);

        // Verify ALL part cells exist and match rootState before mutating (verbatim CreatePartVariantInteraction)
        List<Cell> targetCells = new ArrayList<>(layout.partCount());
        List<BlockStateData> targetStates = new ArrayList<>(layout.partCount());
        for (int i = 0; i < layout.partCount(); i++) {
            Cell off = layout.offset(i, facing, right);
            Cell cell = new Cell(rootCell.x() + off.x(), rootCell.y() + off.y(), rootCell.z() + off.z());
            BlockStateData partState = space.getBlock(cell);
            if (!partState.blockId().equals(rootState.blockId())
                    || horizontalFacingOrDefault(partState, null) != facing
                    || "right".equals(partState.propertyOrDefault("hinge", "left")) != right
                    || partState.intProperty("part", -1) != i
                    || !Objects.equals(partState.properties().get("alternate"), expectedAlt)) {
                return InteractOutcome.NoOp.PASS;
            }
            targetCells.add(cell);
            targetStates.add(partState.withProperty("alternate", nextAlt));
        }

        space.runBulkStructureEdit(() -> {
            for (int i = 0; i < targetCells.size(); i++) {
                space.setBlock(targetCells.get(i), targetStates.get(i));
            }
        });
        return new InteractOutcome.BlockStateUpdated(
                req.msg().carriageId(), targetCells, null, true);
    }

    private InteractOutcome handleCrh2aHead(InteractRequest req, Cell localCell) {
        SignageTool activeTool = SignageTool.fromItemId(activeHandItem(req));
        SignageTool otherTool = SignageTool.fromItemId(otherHandItem(req));
        if (SignageToolService.canOpenEditor(SignageEditorKind.CRH2A_HEAD_NUMBER, activeTool, otherTool,
                req.msg().sneaking(), true, req.mayBuild(), req.spectator(), false)) {
            return new InteractOutcome.OpenEditor(
                    SignageEditorKind.CRH2A_HEAD_NUMBER, req.msg().carriageId(), localCell, localCell, 0, true);
        }
        return InteractOutcome.NoOp.PASS;
    }

    // =========================================================================
    // ModelWorkbench Moving Coupler, Door & Collider Handler (Direct anchorOffset)
    // =========================================================================

    private InteractOutcome handleModelWorkbenchInteraction(
            InteractRequest req,
            ConsistTopology topology,
            CarriageBlockSpace space,
            CarriageDefinition def,
            Cell localCell,
            BlockStateData state) {
        Cell anchorCell = resolveWorkbenchAnchor(space, localCell, state);
        if (anchorCell != null) {
            BlockStateData anchorState = space.getBlock(anchorCell);
            if (BLOCK_MODEL_WORKBENCH.equals(anchorState.blockId())) {
                ModelWorkbenchCellData wbData = anchorState.payloadAs(ModelWorkbenchCellData.class).orElse(null);
                if (wbData != null && wbData.hasCouplerRoots()) {
                    PickSubPart subPart = req.msg().subPart();
                    if (subPart == PickSubPart.COUPLER_HEAD
                            || subPart == PickSubPart.COUPLER_ADAPTER
                            || (subPart == PickSubPart.DEFAULT
                                    && !wbData.hasDoorRoots()
                                    && wbData.pureStaticCollisionBoxes().isEmpty()
                                    && findBestEndpointAtCell(def, anchorCell, req.msg().localHitPoint()) != null)) {
                        return handleCouplerInteraction(req, topology, space, def, anchorCell, anchorState);
                    }
                }
            }
        }
        return handleModelWorkbenchDoor(req, space, localCell, state);
    }

    private InteractOutcome handleModelWorkbenchDoor(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state) {
        if (req.msg().offhand() || req.msg().sneaking()) {
            return InteractOutcome.NoOp.PASS;
        }

        Cell anchorCell = resolveWorkbenchAnchor(space, localCell, state);
        if (anchorCell == null) {
            return InteractOutcome.NoOp.PASS;
        }
        BlockStateData anchorState = space.getBlock(anchorCell);
        if (!BLOCK_MODEL_WORKBENCH.equals(anchorState.blockId())) {
            return InteractOutcome.NoOp.PASS;
        }
        ModelWorkbenchCellData wbData = anchorState.payloadAs(ModelWorkbenchCellData.class).orElse(null);
        if (wbData == null || !wbData.hasDoorRoots()) {
            return InteractOutcome.NoOp.PASS;
        }
        if (wbData.hasManualDoorInteractBoxes() && req.msg().subPart() != PickSubPart.DOOR_LEAF) {
            return InteractOutcome.NoOp.PASS;
        }

        boolean currentOpen = anchorState.booleanProperty("open", wbData.doorOpen());
        boolean nextOpen = !currentOpen;
        String openStr = Boolean.toString(nextOpen);

        Set<Cell> linkedColliders = new LinkedHashSet<>();
        for (Cell off : wbData.spawnedColliderOffsets()) {
            Cell c = new Cell(anchorCell.x() + off.x(), anchorCell.y() + off.y(), anchorCell.z() + off.z());
            BlockStateData cand = space.getBlock(c);
            if (!BLOCK_MODEL_WORKBENCH_COLLIDER.equals(cand.blockId())) continue;
            Optional<WorkbenchColliderCellData> colData = cand.payloadAs(WorkbenchColliderCellData.class);
            if (colData.isPresent() && colData.get().anchorOffset().isPresent()) {
                Cell explicitOff = colData.get().anchorOffset().get();
                Cell target = new Cell(c.x() + explicitOff.x(), c.y() + explicitOff.y(), c.z() + explicitOff.z());
                if (!anchorCell.equals(target)) {
                    continue;
                }
            }
            linkedColliders.add(c);
        }
        // Also collect any collider whose typed anchorOffset points explicitly to anchorCell,
        // or legacy colliders lacking anchorOffset within range whose resolved anchor matches anchorCell
        for (Map.Entry<Cell, BlockStateData> entry : space.cells().entrySet()) {
            BlockStateData cand = entry.getValue();
            if (!BLOCK_MODEL_WORKBENCH_COLLIDER.equals(cand.blockId())) continue;
            Cell candCell = entry.getKey();
            Optional<WorkbenchColliderCellData> colData = cand.payloadAs(WorkbenchColliderCellData.class);
            if (colData.isPresent() && colData.get().anchorOffset().isPresent()) {
                Cell off = colData.get().anchorOffset().get();
                Cell target = new Cell(
                        candCell.x() + off.x(),
                        candCell.y() + off.y(),
                        candCell.z() + off.z());
                if (anchorCell.equals(target)) {
                    linkedColliders.add(candCell);
                }
            } else {
                int dist = Math.abs(candCell.x() - anchorCell.x())
                        + Math.abs(candCell.y() - anchorCell.y())
                        + Math.abs(candCell.z() - anchorCell.z());
                if (dist <= WORKBENCH_FALLBACK_SCAN_RANGE
                        && anchorCell.equals(resolveWorkbenchAnchor(space, candCell, cand))) {
                    linkedColliders.add(candCell);
                }
            }
        }

        List<Cell> changed = new ArrayList<>(1 + linkedColliders.size());
        space.runBulkStructureEdit(() -> {
            BlockStateData nextAnchor = anchorState
                    .withProperty("open", openStr)
                    .withPayload(wbData.withDoorOpen(nextOpen));
            space.setBlock(anchorCell, nextAnchor);
            changed.add(anchorCell);

            for (Cell colCell : linkedColliders) {
                BlockStateData colState = space.getBlock(colCell);
                if (BLOCK_MODEL_WORKBENCH_COLLIDER.equals(colState.blockId())) {
                    space.setBlock(colCell, colState.withProperty("open", openStr));
                    changed.add(colCell);
                }
            }
        });

        return new InteractOutcome.BlockStateUpdated(
                req.msg().carriageId(),
                changed,
                null,
                1.0f,
                1.0f,
                true,
                null);
    }

    private static Cell resolveWorkbenchAnchor(CarriageBlockSpace space, Cell clickedCell, BlockStateData clickedState) {
        if (BLOCK_MODEL_WORKBENCH.equals(clickedState.blockId())) {
            return clickedCell;
        }
        // Direct typed O(1) lookup via WorkbenchColliderCellData.anchorOffset()
        Optional<WorkbenchColliderCellData> colOpt = clickedState.payloadAs(WorkbenchColliderCellData.class);
        if (colOpt.isPresent() && colOpt.get().anchorOffset().isPresent()) {
            Cell off = colOpt.get().anchorOffset().get();
            return new Cell(clickedCell.x() + off.x(), clickedCell.y() + off.y(), clickedCell.z() + off.z());
        }
        // Fallback only when a collider lacks anchorOffset: find nearest door-bearing anchor within Manhattan 36
        Cell best = null;
        int bestDist = Integer.MAX_VALUE;
        for (Map.Entry<Cell, BlockStateData> entry : space.cells().entrySet()) {
            if (!BLOCK_MODEL_WORKBENCH.equals(entry.getValue().blockId())) continue;
            ModelWorkbenchCellData wb = entry.getValue().payloadAs(ModelWorkbenchCellData.class).orElse(null);
            if (wb == null || !wb.hasDoorRoots()) continue;
            Cell candidate = entry.getKey();
            int dist = Math.abs(candidate.x() - clickedCell.x())
                    + Math.abs(candidate.y() - clickedCell.y())
                    + Math.abs(candidate.z() - clickedCell.z());
            if (dist <= WORKBENCH_FALLBACK_SCAN_RANGE && dist < bestDist) {
                bestDist = dist;
                best = candidate;
            }
        }
        return best;
    }

    // =========================================================================
    // FreePaint Roof Handler (CreateFreePaintRoofInteraction 1:1)
    // =========================================================================

    private InteractOutcome handleFreePaintRoof(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand) {
        if (wrenchHand.isEmpty()) {
            return InteractOutcome.NoOp.PASS;
        }
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        if (req.msg().sneaking()) {
            return new InteractOutcome.SwitchWrenchMode(wrenchHand.get());
        }
        boolean nextOpen = !state.booleanProperty("open", false);
        space.setBlock(localCell, state.withProperty("open", Boolean.toString(nextOpen)));
        return new InteractOutcome.BlockStateUpdated(
                req.msg().carriageId(),
                List.of(localCell),
                nextOpen ? SOUND_IRON_TRAPDOOR_OPEN : SOUND_IRON_TRAPDOOR_CLOSE,
                0.7f,
                nextOpen ? 1.15f : 0.92f,
                true,
                null);
    }

    // =========================================================================
    // Coupler Interaction Handler (Two-Click Coupling, Uncoupling, Adapters, Covers)
    // =========================================================================

    private InteractOutcome handleCouplerInteraction(
            InteractRequest req,
            ConsistTopology topology,
            CarriageBlockSpace space,
            CarriageDefinition def,
            Cell localCell,
            BlockStateData state) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        UUID trainId = topology.trainId();
        UUID carriageId = req.msg().carriageId();
        BlockId blockId = state.blockId();

        CouplingEndpoint ep = findBestEndpointAtCell(def, localCell, req.msg().localHitPoint());
        if (ep == null) {
            return InteractOutcome.NoOp.rejected("missing_coupler_endpoint");
        }

        // 1. Exact cover-vs-head dispatch verbatim to SnapshotCouplerInteraction:
        //    - Covered couplers (CRH2A auto): hitting non-head (!head -> COUPLER_COVER) toggles OPEN without uncoupling.
        //    - Uncovered geometry-backed couplers (Janney / Scharfenberg): hitting base/shaft (DEFAULT) is a no-op.
        //    - Direct head/adapter hits never fail on a fabricated "cover closed" gate.
        boolean hasCovers = hasCouplerCovers(blockId);
        boolean hasKnuckle = hasMovableKnuckle(blockId);
        boolean coverOpen = !hasCovers || state.booleanProperty("open", false);
        BlockId activeItem = activeHandItem(req);
        Optional<CouplerAdapter> heldAdapterOpt = resolveAdapter(activeItem);
        PickSubPart subPart = req.msg().subPart();

        if (!isHarmonyWrench(activeItem)) {
            if (subPart == PickSubPart.COUPLER_COVER) {
                if (!hasCovers) {
                    return InteractOutcome.NoOp.PASS;
                }
                boolean nextOpen = !coverOpen;
                space.setBlock(localCell, state.withProperty("open", Boolean.toString(nextOpen)));
                return new InteractOutcome.BlockStateUpdated(
                        carriageId, List.of(localCell),
                        null, true);
            }
            if (subPart == PickSubPart.DEFAULT
                    && CouplerAdapterRules.surfaceMeshForBlockPath(blockId.path()) != null) {
                if (hasCovers) {
                    boolean nextOpen = !coverOpen;
                    space.setBlock(localCell, state.withProperty("open", Boolean.toString(nextOpen)));
                    return new InteractOutcome.BlockStateUpdated(
                            carriageId, List.of(localCell),
                            null, true);
                }
                return InteractOutcome.NoOp.PASS;
            }
        }

        // 2. Ready-state enforcement (CRH1A telescoping Scharfenberg nose coupler)
        if (!isCouplerReady(space, localCell, req.serverGameTick())) {
            return InteractOutcome.CouplerAction.rejected(
                    carriageId, ep.id(), TextSpec.literal("车钩尚未完全伸出"));
        }

        // 3. Reversible coupler adapter MOUNT
        if (heldAdapterOpt.isPresent()) {
            CouplerAdapter heldAdapter = heldAdapterOpt.get();
            if (!allowsCouplerAdapters(blockId)) {
                return InteractOutcome.CouplerAction.rejected(
                        carriageId, ep.id(), TextSpec.literal("此车钩不支持转换器"));
            }
            if (consists.isEndpointConnected(trainId, ep.id()) || isEndpointApproaching(trainId, ep.id())) {
                return InteractOutcome.CouplerAction.rejected(
                        carriageId, ep.id(), TextSpec.literal("请先解挂后再更换转换器"));
            }
            boolean consumeHeld;
            if (CouplerAdapterRules.resolveAdapterSpec(heldAdapter.itemId()).isPresent()) {
                CouplerAdapterRules.MountOutcome mount = CouplerAdapterRules.evaluateMount(
                        ep.effectiveModel(), true, false, true, "", heldAdapter.itemId(), req.creative());
                if (!mount.allowed()) {
                    return InteractOutcome.CouplerAction.rejected(
                            carriageId, ep.id(), mountRejectMessage(mount.rejectKey()));
                }
                consumeHeld = mount.consumeHeldItem();
            } else {
                if (CouplingRules.isDirectOnly(ep.effectiveModel())) {
                    return InteractOutcome.CouplerAction.rejected(
                            carriageId, ep.id(), mountRejectMessage(CouplerAdapterRules.REJECT_DIRECT_ONLY));
                }
                if (heldAdapter.otherModel(ep.effectiveModel()) == null) {
                    return InteractOutcome.CouplerAction.rejected(
                            carriageId, ep.id(), mountRejectMessage(CouplerAdapterRules.REJECT_INCOMPATIBLE_MODEL));
                }
                consumeHeld = !req.creative();
            }

            // Ensure coupler cell carries typed CouplerCellData so ConsistManager persists AdapterRecord cleanly
            BlockStateData preMountState = space.getBlock(localCell);
            if (preMountState.payload().isEmpty()) {
                space.setBlock(localCell, preMountState.withPayload(CouplerCellData.EMPTY));
            }
            CouplerAdapter stacked = CouplerAdapter.append(ep.model(), ep.adapter(), heldAdapter);
            consists.setCouplingAdapter(carriageId, ep.id(), stacked);
            installRuntimeAdapter(trainId, ep.id(), heldAdapter);

            List<Cell> changedCells = new ArrayList<>(1);
            BlockStateData postMountState = space.getBlock(localCell);
            boolean stateDirty = false;
            if (postMountState.payloadAs(CouplerCellData.class).isPresent()) {
                CouplerCellData curData = postMountState.payloadAs(CouplerCellData.class).get();
                boolean exposed = CouplerAdapterRules.isRescueKnuckleExposed(ep.model(), stacked.outer().itemId());
                CouplerCellData.RescueKnuckleState syncedKnuckle = curData.rescueKnuckle()
                        .orElse(CouplerCellData.RescueKnuckleState.DEFAULT)
                        .sync(exposed, false, req.serverGameTick());
                postMountState = postMountState.withPayload(curData.withRescueKnuckle(syncedKnuckle));
                stateDirty = true;
            }
            if (CouplerAdapterRules.shouldCloseJanneyKnuckleOnMount(ep.model(), hasCovers, hasKnuckle)
                    && postMountState.properties().containsKey("open")
                    && postMountState.booleanProperty("open", true)) {
                postMountState = postMountState.withProperty("open", "false");
                stateDirty = true;
            }
            if (stateDirty) {
                space.setBlock(localCell, postMountState);
            }
            changedCells.add(localCell);
            clearSelectionsReferencingEndpoint(ep.id());
            return new InteractOutcome.CouplerAction(
                    carriageId, ep.id(), InteractOutcome.CouplerAction.Kind.MOUNTED_ADAPTER,
                    TextSpec.literal("已安装车钩转换器"), consumeHeld, "", changedCells);
        }

        // 4. Reversible coupler adapter UNMOUNT (sneak + empty active hand; UNCONDITIONAL Creative refund!)
        if (req.msg().sneaking() && isEmptyItem(activeItem)) {
            if (ep.adapter() == null) {
                return InteractOutcome.NoOp.PASS;
            }
            if (consists.isEndpointConnected(trainId, ep.id()) || isEndpointApproaching(trainId, ep.id())) {
                return InteractOutcome.CouplerAction.rejected(
                        carriageId, ep.id(), TextSpec.literal("请先解挂后再拆卸转换器"));
            }
            CouplerAdapter outer = ep.adapter().outer();
            CouplerAdapterRules.UnmountOutcome unmount =
                    CouplerAdapterRules.evaluateUnmount(outer.itemId(), false, req.creative());
            if (!unmount.allowed()) {
                return InteractOutcome.NoOp.PASS;
            }
            CouplerAdapter remaining = ep.adapter().withoutOuter(ep.model());
            consists.setCouplingAdapter(carriageId, ep.id(), remaining);
            removeRuntimeAdapter(trainId, ep.id());

            List<Cell> changedCells = new ArrayList<>(1);
            BlockStateData postUnmountState = space.getBlock(localCell);
            boolean stateDirty = false;
            if (postUnmountState.payloadAs(CouplerCellData.class).isPresent()) {
                CouplerCellData curData = postUnmountState.payloadAs(CouplerCellData.class).get();
                boolean exposed = remaining != null
                        && CouplerAdapterRules.isRescueKnuckleExposed(ep.model(), remaining.outer().itemId());
                CouplerCellData.RescueKnuckleState nextKnuckle = exposed
                        ? curData.rescueKnuckle().orElse(CouplerCellData.RescueKnuckleState.DEFAULT)
                                .sync(true, false, req.serverGameTick())
                        : null;
                postUnmountState = postUnmountState.withPayload(curData.withRescueKnuckle(nextKnuckle));
                stateDirty = true;
            }
            if (CouplerAdapterRules.shouldReopenJanneyKnuckleOnUnmount(ep.model(), hasCovers, hasKnuckle)
                    && postUnmountState.properties().containsKey("open")
                    && !postUnmountState.booleanProperty("open", false)) {
                postUnmountState = postUnmountState.withProperty("open", "true");
                stateDirty = true;
            }
            if (stateDirty) {
                space.setBlock(localCell, postUnmountState);
            }
            changedCells.add(localCell);
            clearSelectionsReferencingEndpoint(ep.id());
            return new InteractOutcome.CouplerAction(
                    carriageId, ep.id(), InteractOutcome.CouplerAction.Kind.UNMOUNTED_ADAPTER,
                    TextSpec.literal("已拆卸车钩转换器"), false,
                    unmount.returnItemToPlayer() ? unmount.restoredAdapterId() : "",
                    changedCells);
        }

        // 5. Uncouple active connection or cancel active coupling approach
        if (consists.isEndpointConnected(trainId, ep.id())) {
            consists.splitConsistAtEndpoint(trainId, ep.id());
            clearSelectionsReferencingEndpoint(ep.id());
            return new InteractOutcome.CouplerAction(
                    carriageId, ep.id(), InteractOutcome.CouplerAction.Kind.UNCOUPLED,
                    TextSpec.literal("已解挂"), false, "", List.of());
        }
        if (cancelRuntimeApproach(trainId, ep.id())) {
            clearSelectionsReferencingEndpoint(ep.id());
            return new InteractOutcome.CouplerAction(
                    carriageId, ep.id(), InteractOutcome.CouplerAction.Kind.CANCELLED_APPROACH,
                    TextSpec.literal("已取消挂接"), false, "", List.of());
        }

        // 6. Two-click selection & coupling (8.0m max distance, 30s timeout, facing & obstruction checks)
        CouplerSelection prev = couplerSelections.get(req.playerId());
        boolean expired = prev == null
                || req.serverGameTick() < prev.selectedTick()
                || (req.serverGameTick() - prev.selectedTick()) > SELECTION_TIMEOUT_TICKS
                || !prev.dimensionId().equals(topology.dimensionId());
        if (expired) {
            couplerSelections.put(req.playerId(), new CouplerSelection(
                    trainId, carriageId, ep.id(), localCell, topology.dimensionId(), req.serverGameTick()));
            return new InteractOutcome.CouplerAction(
                    carriageId, ep.id(), InteractOutcome.CouplerAction.Kind.SELECTED,
                    TextSpec.literal("已选中车钩"), false, "", List.of());
        }

        couplerSelections.remove(req.playerId());
        if (prev.endpointId().equals(ep.id())) {
            return new InteractOutcome.CouplerAction(
                    carriageId, ep.id(), InteractOutcome.CouplerAction.Kind.DESELECTED,
                    TextSpec.literal("已取消选择"), false, "", List.of());
        }

        ConsistTopology firstTopo = consists.consistOfCarriage(prev.carriageId()).orElse(null);
        CarriageBlockSpace firstSpace = consists.blockSpace(prev.carriageId()).orElse(null);
        CarriageDefinition firstDef = firstTopo == null ? null : firstTopo.definition(prev.carriageId());
        CouplingEndpoint firstEp = firstDef == null ? null : findEndpointById(firstDef, prev.endpointId());
        if (firstTopo == null || firstSpace == null || firstEp == null
                || !firstTopo.isInDimension(topology.dimensionId())) {
            return InteractOutcome.CouplerAction.rejected(
                    carriageId, ep.id(), TextSpec.literal("先前选择的车钩已不在附近"));
        }
        if (!isCouplerReady(firstSpace, prev.localCell(), req.serverGameTick())) {
            return InteractOutcome.CouplerAction.rejected(
                    carriageId, ep.id(), TextSpec.literal("车钩尚未完全伸出"));
        }
        if (firstTopo.trainId().equals(trainId)) {
            return InteractOutcome.CouplerAction.rejected(
                    carriageId, ep.id(), TextSpec.literal("同一列车的车钩不能互相挂接"));
        }
        if (firstTopo.derailState().isDerailed() || topology.derailState().isDerailed()) {
            return InteractOutcome.CouplerAction.rejected(
                    carriageId, ep.id(), TextSpec.literal("脱轨列车无法挂接"));
        }

        TextSpec blocked = couplingObstruction(firstSpace.worldPose(), firstEp, space.worldPose(), ep,
                topology.dimensionId(), req.obstructionChecker());
        if (blocked != null) return InteractOutcome.CouplerAction.rejected(carriageId, ep.id(), blocked);

        CouplingRules.requireRigid(firstEp, ep);
        if (!CouplingRules.canCouple(firstEp, ep)) {
            return InteractOutcome.CouplerAction.rejected(
                    carriageId, ep.id(),
                    TextSpec.literal("车钩型号不匹配：" + firstEp.effectiveModel() + " / " + ep.effectiveModel()));
        }

        Optional<ConsistEnd> firstEnd = consists.resolveCouplingEnd(
                firstTopo.trainId(), prev.carriageId(), firstEp.id());
        Optional<ConsistEnd> secondEnd = consists.resolveCouplingEnd(
                trainId, carriageId, ep.id());
        if (firstEnd.isEmpty() || secondEnd.isEmpty()) {
            return InteractOutcome.CouplerAction.rejected(
                    carriageId, ep.id(), TextSpec.literal("只能使用列车端部的空闲车钩进行挂接"));
        }

        try {
            if (simulationWorld != null
                    && simulationWorld.runtimeState(firstTopo.trainId()).isPresent()
                    && simulationWorld.runtimeState(trainId).isPresent()) {
                if (!simulationWorld.beginCouplingApproach(
                        firstTopo.trainId(), prev.carriageId(), firstEp.id(),
                        trainId, carriageId, ep.id(), 0.5)) {
                    return InteractOutcome.CouplerAction.rejected(
                            carriageId, ep.id(), TextSpec.literal("挂接失败"));
                }
                clearSelectionsReferencingEndpoint(firstEp.id());
                clearSelectionsReferencingEndpoint(ep.id());
                return new InteractOutcome.CouplerAction(
                        carriageId, ep.id(), InteractOutcome.CouplerAction.Kind.COUPLED,
                        TextSpec.literal("开始挂接"), false, "", List.of());
            }
            ConsistTopology merged = consists.coupleConsists(
                    firstTopo.trainId(), firstEnd.get(),
                    trainId, secondEnd.get(),
                    new CouplingConnection(firstEp.id(), ep.id()));
            if (simulationWorld != null) {
                simulationWorld.coupleConsistsRuntime(
                        firstTopo.trainId(), merged, null, topology.dimensionId());
            }
            clearSelectionsReferencingEndpoint(firstEp.id());
            clearSelectionsReferencingEndpoint(ep.id());
            return new InteractOutcome.CouplerAction(
                    carriageId, ep.id(), InteractOutcome.CouplerAction.Kind.COUPLED,
                    TextSpec.literal("已挂接"), false, "", List.of());
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return InteractOutcome.CouplerAction.rejected(
                    carriageId, ep.id(), TextSpec.literal(ex.getMessage() != null ? ex.getMessage() : "挂接失败"));
        }
    }

    // =========================================================================
    // Seating Handlers (Allowed even when !mayBuild!)
    // =========================================================================

    private InteractOutcome handleYzSeat(
            InteractRequest req, UUID carriageId, Cell localCell, BlockStateData state) {
        if (req.msg().sneaking() || FreePlaceOccupancyPolicy.isCarriagePriorityToolId(activeHandItem(req))) {
            return InteractOutcome.NoOp.PASS;
        }
        Face facing = horizontalFacingOrDefault(state, Face.NORTH);
        int preferred = (req.requestedYzQuadrant() >= 0 && req.requestedYzQuadrant() < 4)
                ? req.requestedYzQuadrant()
                : SeatLayout.getPositionForHit(facing, localCell, req.msg().localHitPoint());
        boolean[] occupied = (req.yzSeatOccupied() != null && req.yzSeatOccupied().length >= 4)
                ? req.yzSeatOccupied()
                : new boolean[4];
        int chosen = SeatLayout.getNearestAvailablePosition(facing, preferred, occupied);
        if (chosen < 0) {
            return InteractOutcome.NoOp.rejected("seat_full");
        }
        Vec offset = SeatLayout.getSeatCoordinates(facing, chosen);
        Vec localSeatPos = new Vec(
                localCell.x() + offset.x(),
                localCell.y() + offset.y(),
                localCell.z() + offset.z());
        return new InteractOutcome.MountSeat(carriageId, localCell, localSeatPos, chosen, SEAT_EYE_HEIGHT, true, false);
    }

    private InteractOutcome handleRzSeat(InteractRequest req, UUID carriageId, Cell localCell) {
        if (req.msg().sneaking() || FreePlaceOccupancyPolicy.isCarriagePriorityToolId(activeHandItem(req))) {
            return InteractOutcome.NoOp.PASS;
        }
        Vec localSeatPos = new Vec(localCell.x() + 0.5, localCell.y(), localCell.z() + 0.5);
        return new InteractOutcome.MountSeat(carriageId, localCell, localSeatPos, 0, SEAT_EYE_HEIGHT, true, false);
    }

    private InteractOutcome handleDriverSeat(
            InteractRequest req, UUID carriageId, Cell localCell, BlockStateData state) {
        if (req.msg().sneaking() || FreePlaceOccupancyPolicy.isCarriagePriorityToolId(activeHandItem(req))) {
            return InteractOutcome.NoOp.PASS;
        }
        Face facing = horizontalFacingOrDefault(state, Face.NORTH);
        Vec northEye = BLOCK_CRH2A_CAB_SEAT.equals(state.blockId())
                ? CRH2A_CAB_SEAT_NORTH_EYE
                : CRH2A_DRIVER_SEAT_NORTH_EYE;
        Vec rotEye = BlockRotation.rotate(northEye, facing);
        Vec localSeatPos = new Vec(localCell.x() + rotEye.x(), localCell.y(), localCell.z() + rotEye.z());
        return new InteractOutcome.MountSeat(carriageId, localCell, localSeatPos, 0, rotEye.y(), true, false);
    }

    private InteractOutcome handleFreePlaceSeat(
            InteractRequest req, UUID carriageId, Cell localCell, BlockStateData state) {
        FreePlaceOccupancyPolicy.InteractionAction action =
                FreePlaceOccupancyPolicy.classifyCarriageInteraction(activeHandItem(req), req.msg().sneaking());
        if (action == FreePlaceOccupancyPolicy.InteractionAction.PASS_TO_CARRIAGE_TOOL) {
            return null; // Do not swallow click; allow downstream carriage tools to evaluate
        }
        if (action != FreePlaceOccupancyPolicy.InteractionAction.TRY_SIT) {
            return InteractOutcome.NoOp.PASS;
        }
        FreePlaceConfig cfg = FreePlaceConfig.fromCellData(
                state.payloadAs(FreePlaceCellData.class).orElse(null));
        List<Vec> positions = cfg.seatWorldPositions(localCell);
        if (positions.isEmpty()) {
            return InteractOutcome.NoOp.PASS;
        }
        List<FreePlaceOccupancyPolicy.SeatSlotState> slots;
        if (!req.freePlaceSeatSlots().isEmpty()) {
            slots = req.freePlaceSeatSlots();
        } else {
            List<FreePlaceOccupancyPolicy.SeatSlotState> generated = new ArrayList<>(positions.size());
            for (int i = 0; i < positions.size(); i++) {
                generated.add(FreePlaceOccupancyPolicy.SeatSlotState.empty(i, positions.get(i)));
            }
            slots = generated;
        }
        FreePlaceOccupancyPolicy.SeatDecision decision =
                FreePlaceOccupancyPolicy.decideSeat(slots, req.msg().localHitPoint(), req.playerId());
        if (decision instanceof FreePlaceOccupancyPolicy.SeatDecision.DismountOwn dismount) {
            return new InteractOutcome.DismountSeat(carriageId, localCell, dismount.slotIndex());
        }
        if (decision instanceof FreePlaceOccupancyPolicy.SeatDecision.SitInSlot sit) {
            int idx = sit.slotIndex();
            Vec seatPos = (idx >= 0 && idx < positions.size())
                    ? positions.get(idx)
                    : slots.get(Math.min(idx, slots.size() - 1)).position();
            return new InteractOutcome.MountSeat(
                    carriageId, localCell, seatPos, idx, SEAT_EYE_HEIGHT, true, sit.evictNonPlayer());
        }
        return InteractOutcome.NoOp.rejected("seat_full");
    }

    // =========================================================================
    // Moving-Carriage Signage & Electronic Passenger Display Handlers
    // =========================================================================

    private InteractOutcome handleMovingSignage(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            Optional<Boolean> wrenchHand,
            BlockId activeItem,
            BlockId otherItem) {
        Cell rootCell = resolveOwnerRoot(space, localCell, state);
        BlockStateData rootState = space.getBlock(rootCell);
        if (rootState.isAir()) {
            rootCell = localCell;
            rootState = state;
        }

        SignageTool activeTool = SignageTool.fromItemId(activeItem);
        SignageTool otherTool = SignageTool.fromItemId(otherItem);

        // 1. Electronic carriage number display (Harmony Wrench -> ELECTRONIC_CARRIAGE_NUMBER editor)
        PanelDisplayLayout displayMount = PanelDisplayLayout.fromName(
                rootState.properties().get(PanelConversionCatalog.PROP_DISPLAY_MOUNT));
        if (wrenchHand.isPresent() && displayMount.hasNumber()) {
            if (!req.mayBuild()) {
                return InteractOutcome.NoOp.rejected("no_build_permission");
            }
            return new InteractOutcome.OpenEditor(
                    SignageEditorKind.ELECTRONIC_CARRIAGE_NUMBER,
                    req.msg().carriageId(), rootCell, localCell, 0, true);
        }

        // 2. Legacy 25-series converted sign blocks (ColoredBrush -> contentOnly=true)
        BlockId rootId = rootState.blockId();
        SignageEditorKind legacyKind = legacySignEditorFor(rootId);
        if (legacyKind != null) {
            if (SignageToolService.canOpenEditor(legacyKind, activeTool, otherTool,
                    req.msg().sneaking(), true, req.mayBuild(), req.spectator(), false)) {
                return new InteractOutcome.OpenEditor(
                        legacyKind, req.msg().carriageId(), rootCell, localCell, 0, true);
            }
            return null;
        }

        // 3. Modern VehicleMarkingPanel (PanelText existing non-blank label OR ColoredBrush markings)
        Optional<SignageCellData.VehicleMarkingPanel> markingOpt =
                rootState.payloadAs(SignageCellData.VehicleMarkingPanel.class);
        if (markingOpt.isPresent()) {
            SignDataModels.VehicleMarkingData markings = SignageToolService.fromCellData(markingOpt.get());
            Face panelFacing = horizontalFacingOrDefault(rootState, Face.NORTH);
            PartCellLayoutCatalog.PartLayout layout = PartCellLayoutCatalog.load(rootId.path());
            boolean right = "right".equals(rootState.propertyOrDefault("hinge", "left"));
            AABB bounds = layout.bounds(panelFacing, right);
            AABB northBounds = layout.northBounds();
            PanelMarkingProfile profile = PanelMarkingProfile.inferFromModelName(rootId.path());
            PanelDisplayColumnKind col = PanelDisplayColumnKind.fromName(
                    rootState.properties().get(PanelConversionCatalog.PROP_DISPLAY_COLUMN));
            PanelAttachmentPicker.PanelDescriptor desc = PanelAttachmentPicker.PanelDescriptor.vehiclePanel(
                    rootCell, rootId, panelFacing,
                    displayMount != PanelDisplayLayout.NONE, displayMount, col, true, bounds,
                    northBounds, profile, markings);

            // 3a. PanelText editing (PanelTextItem OR sneaking+both-hands-empty; strictly existing non-blank on carriage)
            boolean panelTextToolAttempt = activeTool == SignageTool.PANEL_TEXT_ITEM
                    || (req.msg().sneaking() && activeTool == SignageTool.EMPTY_HAND && otherTool == SignageTool.EMPTY_HAND);
            if (panelTextToolAttempt) {
                PanelAttachmentPicker.HitResult hit = PanelAttachmentPicker.resolve(
                        desc, req.msg().hitFace(), req.msg().localHitPoint());
                int slot = -1;
                if (hit.kind() == PanelAttachmentHitKind.PANEL_TEXT) {
                    slot = hit.slot();
                } else {
                    int candidateSlot = PanelAttachmentPicker.markingSlot(
                            panelFacing, northBounds, desc.markingSlots(), rootCell, req.msg().localHitPoint());
                    if (!markings.panelText(candidateSlot).isEmpty()) {
                        slot = candidateSlot;
                    } else if (!markings.panelText(0).isEmpty()) {
                        slot = 0;
                    } else if (desc.markingSlots() > 1 && !markings.panelText(1).isEmpty()) {
                        slot = 1;
                    }
                }
                boolean hasNonBlank = slot >= 0 && !markings.panelText(slot).isEmpty();
                if (SignageToolService.canOpenEditor(SignageEditorKind.PANEL_TEXT, activeTool, otherTool,
                        req.msg().sneaking(), true, req.mayBuild(), req.spectator(), hasNonBlank)) {
                    return new InteractOutcome.OpenEditor(
                            SignageEditorKind.PANEL_TEXT, req.msg().carriageId(), rootCell, localCell, slot, true);
                }
                return displayMount != PanelDisplayLayout.NONE ? InteractOutcome.NoOp.PASS : null;
            }

            // 3b. Vehicle Markings editing (ColoredBrush -> contentOnly=true)
            if (SignageToolService.canOpenEditor(SignageEditorKind.VEHICLE_MARKINGS, activeTool, otherTool,
                    req.msg().sneaking(), true, req.mayBuild(), req.spectator(), false)) {
                int slot = PanelAttachmentPicker.markingSlot(
                        panelFacing, northBounds, Math.max(1, desc.markingSlots()), rootCell, req.msg().localHitPoint());
                return new InteractOutcome.OpenEditor(
                        SignageEditorKind.VEHICLE_MARKINGS, req.msg().carriageId(), rootCell, localCell, slot, true);
            }
        }
        return displayMount != PanelDisplayLayout.NONE ? InteractOutcome.NoOp.PASS : null;
    }

    // =========================================================================
    // Standard Carbody Switches (Doors, Windows, End-Faces, Ladders, Pantograph)
    // =========================================================================

    private InteractOutcome handleStandardCarbodySwitches(
            InteractRequest req,
            CarriageBlockSpace space,
            Cell localCell,
            BlockStateData state,
            BlockId activeItem) {
        BlockId blockId = state.blockId();
        String path = blockId.path();

        // Special 25Z level window (ColoredBrush toggles type 0<->1, empty hand toggles mirror)
        if (BLOCK_WINDOW_25Z_LEVEL.equals(blockId)) {
            if (!req.mayBuild()) {
                return InteractOutcome.NoOp.rejected("no_build_permission");
            }
            if (isColoredBrush(activeItem)) {
                int nextType = state.intProperty("type", 0) == 0 ? 1 : 0;
                space.setBlock(localCell, state.withProperty("type", Integer.toString(nextType)));
                return new InteractOutcome.BlockStateUpdated(
                        req.msg().carriageId(), List.of(localCell), null, true);
            }
            if (!req.msg().offhand() && isEmptyItem(req.mainHandItem()) && !req.msg().sneaking()
                    && state.properties().containsKey("mirror")) {
                boolean nextMirror = !state.booleanProperty("mirror", false);
                space.setBlock(localCell, state.withProperty("mirror", Boolean.toString(nextMirror)));
                return new InteractOutcome.BlockStateUpdated(
                        req.msg().carriageId(), List.of(localCell),
                        nextMirror ? SOUND_WOODEN_DOOR_OPEN : SOUND_WOODEN_DOOR_CLOSE, true);
            }
            return InteractOutcome.NoOp.PASS;
        }

        // Special 25Z mid multi-type panel (ColoredBrush cycles type if present)
        if (BLOCK_PANEL_25Z_MID.equals(blockId) && isColoredBrush(activeItem)
                && state.properties().containsKey("type")) {
            if (!req.mayBuild()) {
                return InteractOutcome.NoOp.rejected("no_build_permission");
            }
            int nextType = (state.intProperty("type", 0) + 1) % 3;
            space.setBlock(localCell, state.withProperty("type", Integer.toString(nextType)));
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, true);
        }

        if (req.msg().offhand() || req.msg().sneaking()) {
            return InteractOutcome.NoOp.PASS;
        }

        // Pantograph raise/lower
        if (BLOCK_PANTOGRAPH.equals(blockId)) {
            if (!req.mayBuild()) {
                return InteractOutcome.NoOp.rejected("no_build_permission");
            }
            if (!CarbodyPartSwitches.togglePantograph(space, localCell)) {
                return InteractOutcome.NoOp.PASS;
            }
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell), null, true);
        }

        // 25B/G isolation door (single-cell trapdoor-like door)
        if (BLOCK_ISOLATION_DOOR_25BG.equals(blockId) && state.properties().containsKey("open")) {
            if (!req.mayBuild()) {
                return InteractOutcome.NoOp.rejected("no_build_permission");
            }
            if (!CarbodyPartSwitches.toggleDoor(space, localCell)) {
                return InteractOutcome.NoOp.PASS;
            }
            return new InteractOutcome.BlockStateUpdated(
                    req.msg().carriageId(), List.of(localCell),
                    null, true);
        }

        // Standard two-half doors (Series25 DOORS_25, CR200J doors, generic half+open doors)
        String half = state.properties().get("half");
        if (("lower".equals(half) || "upper".equals(half)) && state.properties().containsKey("open")) {
            return handleSimpleDoubleDoor(req, space, localCell, state);
        }

        // Openable windows, Series25/CR200J endfaces, ladders, wooden trapdoors, and fence gates with "open"
        if (state.properties().containsKey("open")) {
            boolean isWindow = path.contains("window");
            boolean isEndFace = path.startsWith("end_face_");
            boolean isLadder = path.startsWith("ladder_");
            boolean isTrapdoor = path.contains("trapdoor") && !path.contains("iron_trapdoor");
            boolean isFenceGate = path.contains("fence_gate");
            if (isWindow || isEndFace || isLadder || isTrapdoor || isFenceGate) {
                if (!req.mayBuild()) {
                    return InteractOutcome.NoOp.rejected("no_build_permission");
                }
                boolean nextOpen = !state.booleanProperty("open", false);
                if (!CarbodyPartSwitches.toggleWindow(space, localCell)) {
                    return InteractOutcome.NoOp.PASS;
                }
                String sound = isEndFace ? null
                        : ((isWindow || isFenceGate)
                                ? (nextOpen ? SOUND_WOODEN_DOOR_OPEN : SOUND_WOODEN_DOOR_CLOSE)
                                : (nextOpen ? SOUND_IRON_TRAPDOOR_OPEN : SOUND_IRON_TRAPDOOR_CLOSE));
                return new InteractOutcome.BlockStateUpdated(
                        req.msg().carriageId(), List.of(localCell), sound, true);
            }
        }

        return InteractOutcome.NoOp.PASS;
    }

    private InteractOutcome handleSimpleDoubleDoor(
            InteractRequest req, CarriageBlockSpace space, Cell localCell, BlockStateData state) {
        if (req.msg().offhand() || req.msg().sneaking()) {
            return InteractOutcome.NoOp.PASS;
        }
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        DoorPair pair = resolveMatchingDoorPair(space, localCell, state, false);
        if (pair == null) {
            return InteractOutcome.NoOp.PASS;
        }
        if (!CarbodyPartSwitches.toggleDoor(space, pair.lowerCell())) {
            return InteractOutcome.NoOp.PASS;
        }
        return new InteractOutcome.BlockStateUpdated(
                req.msg().carriageId(),
                List.of(pair.lowerCell(), pair.upperCell()),
                null,
                true);
    }

    // =========================================================================
    // Coupler Policy, Endpoint Matching & Runtime Synchronization Helpers
    // =========================================================================

    private boolean isRegisteredCouplerBlock(BlockStateData state) {
        BlockId id = state.blockId();
        if (BLOCK_CRH2A_AUTO_COUPLER.equals(id)
                || BLOCK_GENERAL_JANNEY.equals(id)
                || BLOCK_SCHARFENBERG_COUPLER.equals(id)
                || BLOCK_CRH1A_ENDFACE.equals(id)
                || BLOCK_C25G_ENDFACE.equals(id)
                || BLOCK_CRH2A_ENDFACE.equals(id)
                || BLOCK_SS7D_HEAD.equals(id)
                || BLOCK_CRH1A_HEAD.equals(id)) {
            return true;
        }
        if (BLOCK_MODEL_WORKBENCH.equals(id)
                && state.payloadAs(ModelWorkbenchCellData.class).map(ModelWorkbenchCellData::hasCouplerRoots).orElse(false)) {
            return true;
        }
        if (couplerRegistry != null && couplerRegistry.findType(id).isPresent()) {
            return true;
        }
        return couplerCatalog != null && couplerCatalog.find(state).isPresent();
    }

    private static boolean allowsCouplerAdapters(BlockId id) {
        if (BLOCK_CRH1A_HEAD.equals(id) || BLOCK_SCHARFENBERG_COUPLER.equals(id) || BLOCK_SS7D_HEAD.equals(id)
                || BLOCK_MODEL_WORKBENCH.equals(id) || BLOCK_MODEL_WORKBENCH_COLLIDER.equals(id)) {
            return false;
        }
        if (BLOCK_C25G_ENDFACE.equals(id)) return Carriage25Pack.ENDFACE_ALLOWS_ADAPTERS;
        if (BLOCK_CRH2A_AUTO_COUPLER.equals(id)) return Crh2aPack.AUTO_COUPLER_POLICY.allowsAdapters();
        if (BLOCK_CRH2A_ENDFACE.equals(id)) return Crh2aPack.ENDFACE_COUPLER_POLICY.allowsAdapters();
        if (BLOCK_CRH1A_ENDFACE.equals(id)) return Crh1aPack.ENDFACE_COUPLER_POLICY.allowsAdapters();
        if (BLOCK_GENERAL_JANNEY.equals(id)) return Series25Pack.JANNEY_ALLOWS_ADAPTERS;
        return true;
    }

    private static boolean hasCouplerCovers(BlockId id) {
        return BLOCK_CRH2A_AUTO_COUPLER.equals(id);
    }

    private static boolean hasMovableKnuckle(BlockId id) {
        return BLOCK_GENERAL_JANNEY.equals(id);
    }

    public static boolean isCouplerReady(CarriageBlockSpace space, CouplingEndpoint endpoint, long serverGameTick) {
        Point3 center = endpoint.blockCenter();
        Cell cell = new Cell((int) Math.floor(center.x()), (int) Math.floor(center.y()), (int) Math.floor(center.z()));
        return isCouplerReady(space, cell, serverGameTick);
    }

    private static boolean isCouplerReady(CarriageBlockSpace space, Cell cell, long serverGameTick) {
        BlockStateData state = space.getBlock(cell);
        if (!BLOCK_CRH1A_HEAD.equals(state.blockId())) {
            return true;
        }
        boolean open = state.booleanProperty("open", false);
        HeadCellData.Crh1Head crh1 = state.payloadAs(HeadCellData.Crh1Head.class)
                .orElse(HeadCellData.Crh1Head.DEFAULT);
        return crh1.ready(open, serverGameTick);
    }

    private void releaseEndpointOnStateClose(UUID trainId, CarriageDefinition def, Cell localCell) {
        CouplingEndpoint ep = findEndpointAtCell(def, localCell);
        if (ep == null) return;
        cancelRuntimeApproach(trainId, ep.id());
        if (consists.isEndpointConnected(trainId, ep.id())) {
            consists.splitConsistAtEndpoint(trainId, ep.id());
        }
        clearSelectionsReferencingEndpoint(ep.id());
    }

    private void installRuntimeAdapter(UUID trainId, UUID endpointId, CouplerAdapter adapter) {
        if (simulationWorld == null) return;
        simulationWorld.runtimeState(trainId).ifPresent(st -> {
            try {
                st.runtime().installCouplerAdapter(endpointId, adapter);
            } catch (RuntimeException ignored) {
                // Runtime already synchronized or endpoint detached
            }
        });
    }

    private void removeRuntimeAdapter(UUID trainId, UUID endpointId) {
        if (simulationWorld == null) return;
        simulationWorld.runtimeState(trainId).ifPresent(st -> {
            try {
                st.runtime().removeCouplerAdapter(endpointId);
            } catch (RuntimeException ignored) {
                // Runtime already synchronized or endpoint detached
            }
        });
    }

    private boolean isEndpointApproaching(UUID trainId, UUID endpointId) {
        if (simulationWorld == null) return false;
        Optional<TrainSimulationWorld.ConsistState> st = simulationWorld.runtimeState(trainId);
        if (st.isEmpty()) return false;
        for (VehicleRuntime.CouplingState cs : st.get().runtime().couplingStates()) {
            if (!cs.connected() && (cs.first().equals(endpointId) || cs.second().equals(endpointId))) {
                return true;
            }
        }
        return false;
    }

    private boolean cancelRuntimeApproach(UUID trainId, UUID endpointId) {
        if (!isEndpointApproaching(trainId, endpointId)) {
            return false;
        }
        simulationWorld.runtimeState(trainId).ifPresent(st -> st.runtime().cancelCoupling(endpointId));
        return true;
    }

    private void updateEndpointVariantVisual(
            UUID trainId, UUID carriageId, CarriageDefinition def, Cell localCell, String nextVariant) {
        CouplingEndpoint ep = findEndpointAtCell(def, localCell);
        if (ep == null || ep.visual() == null) return;
        CouplingEndpoint.Visual oldVis = ep.visual();
        CouplingEndpoint.RenderState fixed = updateVariantProp(oldVis.fixed(), nextVariant);
        CouplingEndpoint.RenderState shifted = updateVariantProp(oldVis.shiftedFixed(), nextVariant);
        if (Objects.equals(fixed, oldVis.fixed()) && Objects.equals(shifted, oldVis.shiftedFixed())) {
            return;
        }
        CouplingEndpoint.Visual updatedVis = new CouplingEndpoint.Visual(
                oldVis.facing(), fixed, shifted, oldVis.moving(), oldVis.origin(), oldVis.movingOffset());
        List<CouplingEndpoint> updatedEndpoints = new ArrayList<>(def.baseCouplings().size());
        for (CouplingEndpoint e : def.baseCouplings()) {
            if (e.id().equals(ep.id())) {
                updatedEndpoints.add(new CouplingEndpoint(
                        e.id(), e.blockCenter(), e.facing(), e.axis(),
                        e.start(), e.complete(), e.kind(), e.maxExtension(),
                        e.model(), e.adapter(), updatedVis));
            } else {
                updatedEndpoints.add(e);
            }
        }
        consists.updateCarriageDefinition(carriageId, def.withBaseCouplings(updatedEndpoints));
        if (simulationWorld != null) {
            simulationWorld.runtimeState(trainId).ifPresent(st -> st.runtime().updateCouplerVisual(ep.id(), updatedVis));
        }
    }

    private static CouplingEndpoint.RenderState updateVariantProp(
            CouplingEndpoint.RenderState rs, String nextVariant) {
        if (rs == null) return null;
        Map<String, String> nextProps = new LinkedHashMap<>(rs.properties());
        nextProps.put("variant", nextVariant);
        return new CouplingEndpoint.RenderState(rs.block(), nextProps);
    }

    private void clearSelectionsReferencingEndpoint(UUID endpointId) {
        couplerSelections.entrySet().removeIf(e -> e.getValue().endpointId().equals(endpointId));
    }

    private Optional<CouplerAdapter> resolveAdapter(BlockId itemId) {
        if (isEmptyItem(itemId)) return Optional.empty();
        String key = itemId.toString();
        if (couplerRegistry != null) {
            Optional<CouplerAdapter> reg = couplerRegistry.findAdapter(key);
            if (reg.isPresent()) return reg;
        }
        return CouplerAdapterRules.resolveAdapterSpec(key).map(spec -> new CouplerAdapter(
                spec.itemId(), spec.firstModel(), spec.secondModel(), spec.thickness(), spec.offset()));
    }

    private static CouplingEndpoint findBestEndpointAtCell(CarriageDefinition def, Cell cell, Vec localHitPoint) {
        List<CouplingEndpoint> exactMatches = null;
        for (CouplingEndpoint ep : def.couplings()) {
            Point3 c = ep.blockCenter();
            int cx = (int) Math.floor(c.x());
            int cy = (int) Math.floor(c.y());
            int cz = (int) Math.floor(c.z());
            if (cx == cell.x() && cy == cell.y() && cz == cell.z()) {
                if (exactMatches == null) exactMatches = new ArrayList<>(2);
                exactMatches.add(ep);
            }
        }
        if (exactMatches != null) {
            if (exactMatches.size() == 1 || localHitPoint == null) {
                return exactMatches.get(0);
            }
            CouplingEndpoint closest = exactMatches.get(0);
            double bestDistSq = Double.POSITIVE_INFINITY;
            for (CouplingEndpoint ep : exactMatches) {
                double dSq = pointToSegmentDistSq(localHitPoint, ep.localPivot(), ep.localComplete());
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    closest = ep;
                }
            }
            return closest;
        }
        return findEndpointAtCell(def, cell);
    }

    private static double pointToSegmentDistSq(Vec p, Point3 a, Point3 b) {
        double abx = b.x() - a.x(), aby = b.y() - a.y(), abz = b.z() - a.z();
        double apx = p.x() - a.x(), apy = p.y() - a.y(), apz = p.z() - a.z();
        double abLenSq = abx * abx + aby * aby + abz * abz;
        double t = abLenSq > 1e-9 ? Math.max(0.0, Math.min(1.0, (apx * abx + apy * aby + apz * abz) / abLenSq)) : 0.0;
        double dx = p.x() - (a.x() + abx * t);
        double dy = p.y() - (a.y() + aby * t);
        double dz = p.z() - (a.z() + abz * t);
        return dx * dx + dy * dy + dz * dz;
    }

    private static CouplingEndpoint findEndpointAtCell(CarriageDefinition def, Cell cell) {
        for (CouplingEndpoint ep : def.couplings()) {
            Point3 c = ep.blockCenter();
            int cx = (int) Math.floor(c.x());
            int cy = (int) Math.floor(c.y());
            int cz = (int) Math.floor(c.z());
            if (cx == cell.x() && cy == cell.y() && cz == cell.z()) {
                return ep;
            }
        }
        double targetX = cell.x() + 0.5;
        double targetY = cell.y() + 0.5;
        double targetZ = cell.z() + 0.5;
        CouplingEndpoint best = null;
        double bestDistSq = ENDPOINT_CELL_MATCH_TOLERANCE_SQ;
        for (CouplingEndpoint ep : def.couplings()) {
            Point3 c = ep.blockCenter();
            double dx = c.x() - targetX;
            double dy = c.y() - targetY;
            double dz = c.z() - targetZ;
            double dSq = dx * dx + dy * dy + dz * dz;
            if (dSq <= bestDistSq) {
                bestDistSq = dSq;
                best = ep;
            }
        }
        return best;
    }

    private static CouplingEndpoint findEndpointById(CarriageDefinition def, UUID endpointId) {
        for (CouplingEndpoint ep : def.couplings()) {
            if (ep.id().equals(endpointId)) {
                return ep;
            }
        }
        return null;
    }

    /** Shared by hand coupling and backend-operated track couplers. */
    public static TextSpec couplingObstruction(Pose firstPose, CouplingEndpoint firstEp, Pose secondPose,
            CouplingEndpoint ep, String dimension, BlockObstructionChecker obstruction) {
        Vec worldFirst = worldCompletePoint(firstPose, firstEp);
        Vec worldSecond = worldCompletePoint(secondPose, ep);
        Vec separation = worldSecond.subtract(worldFirst);
        double distSq = separation.lengthSquared();
        if (!Double.isFinite(distSq) || distSq > MAX_COUPLING_DISTANCE_M * MAX_COUPLING_DISTANCE_M) {
            return TextSpec.literal("两车钩相距超过8格");
        }

        Vec firstDir = worldFacingDir(firstPose, firstEp.facing());
        Vec secondDir = worldFacingDir(secondPose, ep.facing());
        boolean facingEachOther;
        if (distSq <= OVERLAP_DIST_SQ) {
            facingEachOther = firstDir.dot(secondDir) <= -FACING_DOT_TOLERANCE;
        } else if (separation.dot(firstDir) >= -1e-5) {
            facingEachOther = true;
        } else if (firstDir.dot(secondDir) <= -0.5) {
            // Opposing couplers pressed nose-to-nose can slightly overlap past their contact planes
            // while their pivot pins remain properly ordered in front of each other.
            Vec pivotSep = worldPivotPoint(secondPose, ep).subtract(worldPivotPoint(firstPose, firstEp));
            double maxOverlap = Math.max(1.5, firstEp.maxExtension() + ep.maxExtension() + 0.5);
            facingEachOther = distSq <= maxOverlap * maxOverlap
                    && pivotSep.dot(firstDir) > 1e-4
                    && pivotSep.dot(secondDir) < -1e-4;
        } else {
            facingEachOther = false;
        }
        if (!facingEachOther) {
            return TextSpec.literal("目标不在车钩前方");
        }

        if (obstruction != null
                && obstruction.isObstructed(dimension, worldFirst, worldSecond)) {
            return TextSpec.literal("两车钩之间有方块阻挡");
        }

        // Preserve verbatim rigid-only UnsupportedOperationException contract (Override #1)
        return null;
    }

    private static Vec worldCompletePoint(Pose pose, CouplingEndpoint ep) {
        Point3 local = ep.localComplete();
        return pose.transform(new Vec(local.x(), local.y(), local.z()));
    }

    private static Vec worldPivotPoint(Pose pose, CouplingEndpoint ep) {
        Point3 local = ep.localPivot();
        return pose.transform(new Vec(local.x(), local.y(), local.z()));
    }

    private static Vec worldFacingDir(Pose pose, CouplingFacing facing) {
        Vec local = switch (facing) {
            case NORTH -> new Vec(0.0, 0.0, -1.0);
            case SOUTH -> new Vec(0.0, 0.0, 1.0);
            case EAST -> new Vec(1.0, 0.0, 0.0);
            case WEST -> new Vec(-1.0, 0.0, 0.0);
        };
        return pose.rotation().rotate(local);
    }

    private static TextSpec mountRejectMessage(String rejectKey) {
        return switch (rejectKey) {
            case CouplerAdapterRules.REJECT_COVER_CLOSED -> TextSpec.literal("请先打开车钩护罩");
            case CouplerAdapterRules.REJECT_ALREADY_MOUNTED -> TextSpec.literal("此车钩已安装转换器");
            case CouplerAdapterRules.REJECT_DIRECT_ONLY, CouplerAdapterRules.REJECT_ADAPTERS_DISALLOWED ->
                    TextSpec.literal("此车钩不支持转换器");
            case CouplerAdapterRules.REJECT_INCOMPATIBLE_MODEL -> TextSpec.literal("车钩转换器型号不兼容");
            default -> TextSpec.literal("无法安装车钩转换器");
        };
    }

    // =========================================================================
    // Shared Structural, Geometry & Tool Utility Helpers
    // =========================================================================

    private record DoorPair(Cell lowerCell, BlockStateData lowerState, Cell upperCell, BlockStateData upperState) {}

    private record LocalSegment(Vec from, Vec to, Vec hit) {}

    private static DoorPair resolveMatchingDoorPair(
            CarriageBlockSpace space, Cell pos, BlockStateData state, boolean requireAllPropsMatch) {
        String half = state.properties().get("half");
        if (!"lower".equals(half) && !"upper".equals(half)) {
            return null;
        }
        Cell lowerCell = "upper".equals(half) ? new Cell(pos.x(), pos.y() - 1, pos.z()) : pos;
        Cell upperCell = new Cell(lowerCell.x(), lowerCell.y() + 1, lowerCell.z());
        BlockStateData lower = space.getBlock(lowerCell);
        BlockStateData upper = space.getBlock(upperCell);
        if (!lower.blockId().equals(state.blockId()) || !upper.blockId().equals(state.blockId())) {
            return null;
        }
        if (!"lower".equals(lower.properties().get("half")) || !"upper".equals(upper.properties().get("half"))) {
            return null;
        }
        if (requireAllPropsMatch) {
            if (lower.properties().size() != upper.properties().size()) {
                return null;
            }
            for (Map.Entry<String, String> entry : lower.properties().entrySet()) {
                if ("half".equals(entry.getKey())) continue;
                if (!entry.getValue().equals(upper.properties().get(entry.getKey()))) {
                    return null;
                }
            }
        }
        return new DoorPair(lowerCell, lower, upperCell, upper);
    }

    private static Cell resolveOwnerRoot(CarriageBlockSpace space, Cell pos, BlockStateData state) {
        if (state.properties().containsKey("owner_x")
                && state.properties().containsKey("owner_y")
                && state.properties().containsKey("owner_z")) {
            int ox = state.intProperty("owner_x", BlockStateData.OWNER_OFFSET_BIAS);
            int oy = state.intProperty("owner_y", BlockStateData.OWNER_OFFSET_BIAS);
            int oz = state.intProperty("owner_z", BlockStateData.OWNER_OFFSET_BIAS);
            Cell candidate = new Cell(
                    pos.x() + ox - BlockStateData.OWNER_OFFSET_BIAS,
                    pos.y() + oy - BlockStateData.OWNER_OFFSET_BIAS,
                    pos.z() + oz - BlockStateData.OWNER_OFFSET_BIAS);
            return space.inBounds(candidate) && !space.getBlock(candidate).isAir() ? candidate : pos;
        }
        int clickedPart = state.intProperty("part", 0);
        if (clickedPart > 0) {
            Face facing = horizontalFacingOrDefault(state, Face.NORTH);
            boolean right = "right".equals(state.propertyOrDefault("hinge", "left"));
            PartCellLayoutCatalog.PartLayout layout = PartCellLayoutCatalog.load(state.blockId().path());
            if (clickedPart < layout.partCount()) {
                Cell clickedOffset = layout.offset(clickedPart, facing, right);
                Cell candidate = new Cell(
                        pos.x() - clickedOffset.x(),
                        pos.y() - clickedOffset.y(),
                        pos.z() - clickedOffset.z());
                if (space.inBounds(candidate)) {
                    BlockStateData rootState = space.getBlock(candidate);
                    if (!rootState.isAir()
                            && rootState.blockId().equals(state.blockId())
                            && horizontalFacingOrDefault(rootState, null) == facing
                            && "right".equals(rootState.propertyOrDefault("hinge", "left")) == right
                            && rootState.intProperty("part", -1) == 0) {
                        return candidate;
                    }
                }
            }
        }
        return pos;
    }

    private static SignageEditorKind legacySignEditorFor(BlockId blockId) {
        if (PanelConversionCatalog.TRAIN_BOTTOM_PANEL_BLOCK.equals(blockId)) {
            return SignageEditorKind.CARRIAGE_TYPE_SIGN;
        }
        if (PanelConversionCatalog.TRAIN_NO_BLOCK.equals(blockId)) {
            return SignageEditorKind.CARRIAGE_NO_SIGN;
        }
        if (PanelConversionCatalog.LAQUERED_BOARD_BLOCK.equals(blockId)) {
            return SignageEditorKind.LACQUERED_BOARD;
        }
        if (PanelConversionCatalog.TRAIN_SPEED_BLOCK.equals(blockId)) {
            return SignageEditorKind.TRAIN_SPEED_SIGN;
        }
        return null;
    }

    private static LocalSegment blockLocalSegment(Pose worldPose, InteractRequest req, Cell localCell) {
        Vec blockOrigin = new Vec(localCell.x(), localCell.y(), localCell.z());
        Vec localEye = inverseTransformPoint(worldPose, req.playerEyeWorld());
        Vec localHit = req.msg().localHitPoint();

        Vec relFrom = localEye.subtract(blockOrigin);
        Vec relHit = localHit.subtract(blockOrigin);
        Vec relTo;
        if (req.playerLookDirWorld() != null) {
            Vec unitWorldDir = normalizeFinite(req.playerLookDirWorld());
            Vec localDir = inverseRotateVec(worldPose, unitWorldDir);
            relTo = relFrom.add(localDir.scale(MAX_INTERACT_REACH_M));
        } else {
            Vec delta = relHit.subtract(relFrom);
            double len = delta.length();
            if (len > 1e-6 && Double.isFinite(len)) {
                relTo = relHit.add(delta.scale(0.5 / len));
            } else {
                Face f = req.msg().hitFace();
                Vec probe = new Vec(f.dx() * 0.05, f.dy() * 0.05, f.dz() * 0.05);
                relFrom = relHit.add(probe);
                relTo = relHit.subtract(probe);
            }
        }
        return new LocalSegment(relFrom, relTo, relHit);
    }

    private static Vec inverseTransformPoint(Pose pose, Vec worldPoint) {
        Quat q = pose.rotation();
        Quat inv = new Quat(-q.x(), -q.y(), -q.z(), q.w());
        return inv.rotate(worldPoint.subtract(pose.position()));
    }

    private static Vec inverseRotateVec(Pose pose, Vec worldVec) {
        Quat q = pose.rotation();
        Quat inv = new Quat(-q.x(), -q.y(), -q.z(), q.w());
        return inv.rotate(worldVec);
    }

    private static BlockId activeHandItem(InteractRequest req) {
        return req.msg().offhand() ? req.offHandItem() : req.mainHandItem();
    }

    private static BlockId otherHandItem(InteractRequest req) {
        return req.msg().offhand() ? req.mainHandItem() : req.offHandItem();
    }

    private static boolean isEmptyItem(BlockId id) {
        return id == null || id.isAir();
    }

    private static boolean isBothHandsEmpty(InteractRequest req) {
        return isEmptyItem(req.mainHandItem()) && isEmptyItem(req.offHandItem());
    }

    private static boolean isHarmonyWrench(BlockId id) {
        return PanelConversionCatalog.ITEM_HARMONY_WRENCH.equals(id)
                || PanelConversionCatalog.ITEM_FLOOR_SWITCHER_LEGACY.equals(id);
    }

    private static boolean isWhiteBrush(BlockId id) {
        return PanelConversionCatalog.ITEM_BRUSH.equals(id);
    }

    private static boolean isColoredBrush(BlockId id) {
        return PanelConversionCatalog.ITEM_COLORED_BRUSH.equals(id);
    }

    private static Optional<Boolean> resolveWrenchHand(InteractRequest req) {
        if (isHarmonyWrench(activeHandItem(req))) {
            return Optional.of(req.msg().offhand());
        }
        if (!req.msg().offhand() && isEmptyItem(req.mainHandItem()) && isHarmonyWrench(req.offHandItem())) {
            return Optional.of(true);
        }
        return Optional.empty();
    }

    private static Optional<Boolean> resolveColoredBrushHand(InteractRequest req) {
        if (isColoredBrush(activeHandItem(req))) {
            return Optional.of(req.msg().offhand());
        }
        if (!req.msg().offhand() && isEmptyItem(req.mainHandItem()) && isColoredBrush(req.offHandItem())) {
            return Optional.of(true);
        }
        return Optional.empty();
    }

    private static Face horizontalFacingOrDefault(BlockStateData state, Face fallback) {
        Face parsed = BlockStateData.parseHorizontalFace(state.properties().get("facing"));
        return parsed != null ? parsed : fallback;
    }

    private static Face rotateCw(Face f) {
        return switch (f) {
            case NORTH -> Face.EAST;
            case EAST -> Face.SOUTH;
            case SOUTH -> Face.WEST;
            case WEST -> Face.NORTH;
            default -> f;
        };
    }

    private static Face rotateCcw(Face f) {
        return switch (f) {
            case NORTH -> Face.WEST;
            case WEST -> Face.SOUTH;
            case SOUTH -> Face.EAST;
            case EAST -> Face.NORTH;
            default -> f;
        };
    }

    private static String cycleValue(List<String> values, String current) {
        int idx = values.indexOf(current);
        return values.get(idx < 0 ? 0 : (idx + 1) % values.size());
    }

    private static double distanceToCell(Pose worldPose, Cell cell, Vec worldEye) {
        Vec localEye = inverseTransformPoint(worldPose, worldEye);
        if (!isFiniteVec(localEye)) {
            return Double.POSITIVE_INFINITY;
        }
        Vec closest = new Vec(
                Math.max(cell.x(), Math.min(cell.x() + 1.0, localEye.x())),
                Math.max(cell.y(), Math.min(cell.y() + 1.0, localEye.y())),
                Math.max(cell.z(), Math.min(cell.z() + 1.0, localEye.z())));
        return ConsistPickTarget.distanceToLocalHit(worldPose, closest, worldEye);
    }

    private static double stickerReachDistance(CarriageBlockSpace space, AttachmentData att, Vec playerEyeWorld) {
        Cell anchor = space.attachmentCells().get(att.attachmentId());
        if (anchor == null) {
            anchor = att.anchorCell().orElse(null);
        }
        double minReach = Double.POSITIVE_INFINITY;
        if (anchor != null) {
            minReach = Math.min(minReach, distanceToCell(space.worldPose(), anchor, playerEyeWorld));
        }
        if (att.payload() instanceof StickerAttachmentPayload sticker) {
            minReach = Math.min(minReach, distanceToCell(space.worldPose(), sticker.anchorCell(), playerEyeWorld));
            for (Cell affected : sticker.affectedCells()) {
                minReach = Math.min(minReach, distanceToCell(space.worldPose(), affected, playerEyeWorld));
            }
        }
        return minReach;
    }

    private static Optional<AttachmentData> findDecalAtClick(
            CarriageBlockSpace space, Cell localCell, Face hitFace) {
        for (AttachmentData att : space.attachmentsAt(localCell)) {
            if (isMatchingDecal(att, hitFace)) {
                return Optional.of(att);
            }
        }
        for (AttachmentData att : space.allAttachments()) {
            if (!isMatchingDecal(att, hitFace)) {
                continue;
            }
            StickerAttachmentPayload sticker = att.payloadAs(StickerAttachmentPayload.class).orElse(null);
            if (sticker != null && (localCell.equals(sticker.anchorCell())
                    || sticker.affectedCells().contains(localCell))) {
                return Optional.of(att);
            }
        }
        return Optional.empty();
    }

    private static boolean isMatchingDecal(AttachmentData att, Face hitFace) {
        if (att == null || (!AttachmentData.KIND_STICKER.equals(att.kind())
                && !(att.payload() instanceof StickerAttachmentPayload))) {
            return false;
        }
        StickerAttachmentPayload sticker = att.payloadAs(StickerAttachmentPayload.class).orElse(null);
        return sticker != null
                && sticker.kind() == StickerAttachmentPayload.Kind.DECAL
                && sticker.faceDir() == hitFace;
    }

    private static boolean isFiniteVec(Vec v) {
        return v != null && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    private static Vec normalizeFinite(Vec v) {
        if (!isFiniteVec(v)) return null;
        double len = v.length();
        if (!(len > 1e-12) || !Double.isFinite(len)) return null;
        Vec unit = v.scale(1.0 / len);
        return isFiniteVec(unit) ? unit : null;
    }
}
