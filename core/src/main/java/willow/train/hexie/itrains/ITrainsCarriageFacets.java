package willow.train.hexie.itrains;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.base.panel.PanelFacet;
import willow.train.hexie.base.panel.PanelFramework;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.PartCellLayoutCatalog;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.itrains.ITrainsTemplateModel.AppearanceData;
import willow.train.hexie.itrains.ITrainsTemplateModel.BogeyData;
import willow.train.hexie.itrains.ITrainsTemplateModel.BogeyEntryData;
import willow.train.hexie.itrains.ITrainsTemplateModel.CarriageNoData;
import willow.train.hexie.itrains.ITrainsTemplateModel.CarriageTypeData;
import willow.train.hexie.itrains.ITrainsTemplateModel.ElectronicNumberData;
import willow.train.hexie.itrains.ITrainsTemplateModel.EndFace25gData;
import willow.train.hexie.itrains.ITrainsTemplateModel.HeadNumberData;
import willow.train.hexie.itrains.ITrainsTemplateModel.LacqueredBoardData;
import willow.train.hexie.itrains.ITrainsTemplateModel.ModernMarkingData;
import willow.train.hexie.itrains.ITrainsTemplateModel.PanelTextData;
import willow.train.hexie.itrains.ITrainsTemplateModel.TrainSpeedData;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BogeyType;
import willow.train.hexie.signage.PanelDisplayLayout;
import willow.train.hexie.signage.PanelMarkingProfile;
import willow.train.hexie.signage.PanelMarkingStyle;

/**
 * Pure-Java unified static &amp; running iTrains carriage scanner and patch planner operating
 * strictly over strong-typed Z0 {@link CellPayload}s and {@link PanelFramework} (zero SNBT, zero
 * Minecraft types).
 *
 * <p>Preserves 100% parity with original {@code StaticiTrainsTargets}, {@code StaticiTrainsScanner},
 * {@code StaticiTrainsApplier}, {@code CreateiTrainsScanner}, and {@code CreateiTrainsApplier}:
 * <ul>
 *   <li><b>P0-2</b>: Handles all standalone bogeys AND {@code crh2a_head} integrated DT206 head
 *       bogeys ({@code bogeyEnabled == true}), sorting static bogeys by {@link #BOGEY_ORDER} and
 *       aligning running bogeys with {@link CarriageDefinition#baseBogeys()}.</li>
 *   <li><b>P1-1.2</b>: Reads/writes authoritative {@link SignageCellData.CarriageNoSign#leftSide()}
 *       (never touching blockstate {@code "open"}).</li>
 *   <li><b>P2-1.8</b>: Clears stale non-sticker attachments on edited signage cells (preserving all
 *       stickers) and reports {@link ApplyPlan#attachmentsMutated()} so callers broadcast updates.</li>
 *   <li><b>AMEND-4</b>: Never auto-converts legacy panels; {@code PanelText} skips blank drafts and
 *       blank slots while preserving {@code x/y}; {@code ModernMarking} falls back only to
 *       {@code clickedModernRoot}; {@code CarriageNo.applySide}, {@code LacqueredBoard.applyXOffset},
 *       and {@code TrainSpeed.applyLayout} are gated strictly to {@code !running}.</li>
 * </ul>
 */
public final class ITrainsCarriageFacets {

    /** Deterministic scan order matching original {@code CreateiTrainsScanner.POS_ORDER} (Y -&gt; X -&gt; Z). */
    public static final Comparator<Cell> POS_ORDER = Comparator
            .comparingInt(Cell::y)
            .thenComparingInt(Cell::x)
            .thenComparingInt(Cell::z);

    /** Deterministic static bogey &amp; 25G end-face order matching {@code StaticiTrainsTargets.BOGEY_ORDER} (X -&gt; Z -&gt; Y). */
    public static final Comparator<Cell> BOGEY_ORDER = Comparator
            .comparingInt(Cell::x)
            .thenComparingInt(Cell::z)
            .thenComparingInt(Cell::y);

    // Exact H:\hexie block IDs
    public static final BlockId TRAIN_BOTTOM_PANEL_BLOCK = BlockId.hexie("train_bottom_panel_block");
    public static final BlockId LAQUERED_BOARD_BLOCK = BlockId.hexie("laquered_board_block");
    public static final BlockId TRAIN_NO_BLOCK = BlockId.hexie("train_no_block");
    public static final BlockId TRAIN_SPEED_BLOCK = BlockId.hexie("train_speed_block");
    public static final BlockId CRH2A_HEAD_BLOCK = BogeySupportResolver.CRH2A_HEAD_BLOCK;
    public static final BlockId CRH2A_HEAD_FLOOR_BLOCK = BogeySupportResolver.CRH2A_HEAD_FLOOR_BLOCK;
    public static final BlockId CRH1A_HEAD_BLOCK = BlockId.hexie("crh1a_head");
    public static final BlockId CRH1A_HEAD_FLOOR_BLOCK = BlockId.hexie("crh1a_head_floor");
    public static final BlockId SS7D_HEAD_BLOCK = BlockId.hexie("ss7d_head");
    public static final BlockId SS7D_HEAD_FLOOR_BLOCK = BlockId.hexie("ss7d_head_floor");
    public static final BlockId ENDFACE_25G_BLOCK = ITrainsPresets.ENDFACE_25G_ID;
    public static final BlockId PANEL_25Z_ORIGINAL_MID_BLOCK = BlockId.hexie("panel_25z_original_mid");
    public static final BlockId WINDOW_25Z_LEVEL_BLOCK = BlockId.hexie("original_color_window_25z_level");
    public static final BlockId SS7D_CARPORT_SIDE_BLOCK = BlockId.hexie("ss7d_carport_side");
    public static final BlockId VEHICLE_PART_MEMBER_BLOCK = BlockId.hexie("vehicle_part_member");

    private static final Set<BlockId> MARKING_SURFACE_BLOCKS = Set.of(
            BlockId.hexie("crh2a_panel_nowindow"),
            BlockId.hexie("crh2a_panel_nowindow_thick"),
            BlockId.hexie("crh2a_panel_small_window"),
            BlockId.hexie("crh2a_panel_wide_window"),
            BlockId.hexie("crh1a_panel_nowindow"),
            BlockId.hexie("crh1a_panel_small_window"),
            BlockId.hexie("crh1a_panel_wide_window"),
            BlockId.hexie("carriage25g_panel_bottom"),
            BlockId.hexie("carriage25g_panel_upper")
    );

    private static final Set<BlockId> TWO_SLOT_MARKING_PANELS = Set.of(
            BlockId.hexie("crh2a_panel_wide_window"),
            BlockId.hexie("crh1a_panel_wide_window")
    );

    private static final Set<BlockId> TWO_HIGH_ONE_WIDE_PANELS = Set.of(
            BlockId.hexie("crh2a_panel_nowindow"),
            BlockId.hexie("crh2a_panel_nowindow_thick"),
            BlockId.hexie("crh2a_panel_small_window"),
            BlockId.hexie("crh1a_panel_nowindow"),
            BlockId.hexie("crh1a_panel_small_window")
    );

    private static final List<Cell> FALLBACK_TWO_HIGH_CELLS = List.of(
            new Cell(0, 0, 0),
            new Cell(0, 1, 0)
    );

    private static final List<Cell> FALLBACK_WIDE_WINDOW_CELLS = List.of(
            new Cell(0, 0, 0),
            new Cell(-1, 0, 0),
            new Cell(-1, 1, 0),
            new Cell(0, 1, 0)
    );

    private static final Set<String> BANNED_BOGEY_PATHS = Set.of(
            "fake_df11g_bogey",
            "crh2a_physical_head_bogey"
    );

    private ITrainsCarriageFacets() {}

    // =========================================================================
    // Public Result DTOs
    // =========================================================================

    /**
     * Complete immutable output of scanning a static or running carriage's strong-typed cells.
     */
    public record ScanOutput(
            ITrainsSnapshot.TargetCounts counts,
            ITrainsTemplateModel data,
            List<ITrainsSnapshot.ExtraFacetSnapshot> extraFacetSnapshots,
            Map<String, Map<String, String>> extraFacets,
            List<Cell> bogeyCellsInOrder,
            List<Cell> bogeyOwnerCellsInOrder,
            ITrainsSnapshot.CarriageStructure structure
    ) {
        public ScanOutput {
            counts = counts == null ? ITrainsSnapshot.TargetCounts.EMPTY : counts;
            data = data == null ? ITrainsTemplateModel.DEFAULT : data.sanitized();
            extraFacetSnapshots = (extraFacetSnapshots == null || extraFacetSnapshots.isEmpty())
                    ? List.of() : List.copyOf(extraFacetSnapshots);
            extraFacets = copyExtraFacetsMap(extraFacets);
            bogeyCellsInOrder = (bogeyCellsInOrder == null || bogeyCellsInOrder.isEmpty())
                    ? List.of() : List.copyOf(bogeyCellsInOrder);
            bogeyOwnerCellsInOrder = (bogeyOwnerCellsInOrder == null || bogeyOwnerCellsInOrder.isEmpty())
                    ? List.of() : List.copyOf(bogeyOwnerCellsInOrder);
            structure = structure == null ? ITrainsSnapshot.CarriageStructure.EMPTY : structure;
        }
    }

    /**
     * Per-bogey change descriptor produced by {@link #planApply} so {@code ITrainsService} can apply
     * exact running-carriage bogey physics ({@code withShiftedBogeyMount} and {@code withBogeyReversed})
     * for both standalone bogeys and {@code crh2a_head} integrated head bogeys.
     */
    public record BogeyEditDelta(
            Cell ownerCell,
            Cell mountCell,
            int runningBogeyIndex,
            boolean xAxis,
            int prevLongitudinal,
            int newLongitudinal,
            boolean prevReversed,
            boolean newReversed,
            boolean fromCrh2Head
    ) {
        public BogeyEditDelta {
            Objects.requireNonNull(ownerCell, "ownerCell");
            Objects.requireNonNull(mountCell, "mountCell");
        }

        public boolean longitudinalChanged() {
            return prevLongitudinal != newLongitudinal;
        }

        public boolean reversedChanged() {
            return prevReversed != newReversed;
        }
    }

    /**
     * Pure planned cell mutations and physics telemetry produced by {@link #planApply} before writing
     * to any {@code BlockSpace} or running {@code ConsistManager}.
     */
    public record ApplyPlan(
            List<TypedCellPatch> patches,
            int appliedCategories,
            int affectedCells,
            boolean attachmentsMutated,
            boolean bogeysMutated,
            int prevFloorHeight,
            int newFloorHeight,
            Map<Cell, BogeyEditDelta> bogeyDeltas
    ) {
        public static final ApplyPlan EMPTY = new ApplyPlan(
                List.of(), 0, 0, false, false,
                BogeyData.DEFAULT_HEIGHT, BogeyData.DEFAULT_HEIGHT, Map.of());

        public ApplyPlan {
            patches = (patches == null || patches.isEmpty()) ? List.of() : List.copyOf(patches);
            appliedCategories = Math.max(0, appliedCategories);
            affectedCells = Math.max(0, affectedCells);
            prevFloorHeight = BogeyTuning.clampHeight(prevFloorHeight);
            newFloorHeight = BogeyTuning.clampHeight(newFloorHeight);
            if (bogeyDeltas == null || bogeyDeltas.isEmpty()) {
                bogeyDeltas = Map.of();
            } else {
                bogeyDeltas = Collections.unmodifiableMap(new LinkedHashMap<>(bogeyDeltas));
            }
        }

        public boolean isEmpty() {
            return patches.isEmpty() && !bogeysMutated;
        }

        public boolean floorHeightChanged() {
            return bogeysMutated && prevFloorHeight != newFloorHeight;
        }

        public List<BogeyEditDelta> orderedBogeyDeltas() {
            return bogeyDeltas.isEmpty() ? List.of() : List.copyOf(bogeyDeltas.values());
        }
    }

    // =========================================================================
    // Public Block / Bogey Classification Utilities
    // =========================================================================

    /**
     * Returns {@code true} for all standalone bogey block paths AND {@code "crh2a_head"} (excluding
     * retired/banned phantom paths {@code fake_df11g_bogey} and {@code crh2a_physical_head_bogey}).
     * Accepts either a bare path ({@code "dt206_bogey"}) or a namespaced ID ({@code "hexie:dt206_bogey"}).
     */
    public static boolean isEditableBogeyPath(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String normalized = path.trim().toLowerCase(Locale.ROOT);
        int colon = normalized.indexOf(':');
        if (colon >= 0) {
            String ns = normalized.substring(0, colon);
            if (!"hexie".equals(ns)) {
                return false;
            }
            normalized = normalized.substring(colon + 1);
        }
        if (normalized.isEmpty() || BANNED_BOGEY_PATHS.contains(normalized)) {
            return false;
        }
        if ("crh2a_head".equals(normalized)) {
            return true;
        }
        try {
            BlockId id = BlockId.hexie(normalized);
            if (BogeySupportResolver.isBuiltinBogeyBlock(id)) {
                return true;
            }
        } catch (IllegalArgumentException ignored) {
            return false;
        }
        return normalized.endsWith("_bogey");
    }

    /** Returns {@code true} for the 9 built-in modular {@code VehicleMarkingSurface} panel blocks. */
    public static boolean isMarkingSurfaceBlock(BlockId blockId) {
        return blockId != null && MARKING_SURFACE_BLOCKS.contains(blockId);
    }

    /** Appearance variants selectable from the 3D overview and the carriage editor. */
    public static boolean isAppearanceBlock(BlockId id) {
        return PANEL_25Z_ORIGINAL_MID_BLOCK.equals(id)
                || WINDOW_25Z_LEVEL_BLOCK.equals(id)
                || SS7D_CARPORT_SIDE_BLOCK.equals(id);
    }

    /** Returns the panel-text slot count ({@code 2} for wide-window panels, {@code 1} otherwise). */
    public static int markingSlots(BlockId blockId) {
        if (blockId == null) return 1;
        if (TWO_SLOT_MARKING_PANELS.contains(blockId)) {
            return 2;
        }
        if (blockId.isHexie() && MARKING_SURFACE_BLOCKS.contains(blockId)) {
            PartCellLayoutCatalog.PartLayout layout = PartCellLayoutCatalog.load(blockId.path());
            AABB bounds = layout.northBounds();
            if ((bounds.maxX() - bounds.minX()) > 1.5) {
                return 2;
            }
        }
        return 1;
    }

    /** Measures occupied carriage bounds independently of the surrounding capture box. */
    public static ITrainsSnapshot.CarriageStructure measureStructure(List<TypedCellSnapshot> cells, boolean running) {
        if (cells == null || cells.isEmpty()) {
            return ITrainsSnapshot.CarriageStructure.EMPTY.withRunning(running);
        }
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        Set<Cell> unique = new LinkedHashSet<>(cells.size());
        for (TypedCellSnapshot snap : cells) {
            if (snap == null || snap.isAir() || !unique.add(snap.cell())) continue;
            Cell c = snap.cell();
            if (c.x() < minX) minX = c.x();
            if (c.x() > maxX) maxX = c.x();
            if (c.y() < minY) minY = c.y();
            if (c.y() > maxY) maxY = c.y();
            if (c.z() < minZ) minZ = c.z();
            if (c.z() > maxZ) maxZ = c.z();
        }
        if (unique.isEmpty()) {
            return ITrainsSnapshot.CarriageStructure.EMPTY.withRunning(running);
        }
        int dx = maxX - minX + 1;
        int dy = maxY - minY + 1;
        int dz = maxZ - minZ + 1;
        return new ITrainsSnapshot.CarriageStructure(
                running,
                unique.size(),
                Math.max(dx, dz),
                Math.min(dx, dz),
                dy,
                dx >= dz
        );
    }

    /**
     * Resolves which built-in iTrains categories are editable by clicking {@code cell} in the 3D
     * overview stage (skipping blank modern marking panels so blank panels do not trigger spurious
     * edit menus).
     */
    public static List<ITrainsCategory> editableCategoriesForCell(
            TypedCellSnapshot cell, List<TypedCellSnapshot> allCells, BogeyRegistry bogeyRegistry) {
        if (cell == null || cell.isAir()) {
            return List.of();
        }
        Map<Cell, TypedCellSnapshot> byCell = indexNonAirCells(allCells);
        byCell.putIfAbsent(cell.cell(), cell);
        List<ITrainsCategory> out = new ArrayList<>();

        if (isAppearanceBlock(cell.blockId())) {
            out.add(ITrainsCategory.APPEARANCE);
        }

        boolean hasAnyCrh2HeadFloor = false;
        for (TypedCellSnapshot s : byCell.values()) {
            if (CRH2A_HEAD_FLOOR_BLOCK.equals(s.blockId())) {
                hasAnyCrh2HeadFloor = true;
                break;
            }
        }
        if (resolveBogeySupportAt(cell, byCell, bogeyRegistry) != null
                || (!hasAnyCrh2HeadFloor && isCrh2HeadCell(cell)
                        && resolveBogeyFromCrh2HeadRoot(cell, byCell, false) != null)) {
            out.add(ITrainsCategory.BOGEY);
        }

        Cell rootCell = resolvePartRoot(cell, byCell);
        TypedCellSnapshot root = byCell.getOrDefault(rootCell, cell);
        if (isCarriageTypeCell(root)) out.add(ITrainsCategory.CARRIAGE_TYPE);
        if (isLacqueredBoardCell(root)) out.add(ITrainsCategory.LACQUERED_BOARD);
        if (isCarriageNoCell(root)) out.add(ITrainsCategory.CARRIAGE_NO);
        if (isTrainSpeedCell(root)) out.add(ITrainsCategory.TRAIN_SPEED);
        if (isCrh2HeadCell(root) || isSs7dHeadCell(root)) out.add(ITrainsCategory.HEAD_NUMBER);
        if (isEndFace25gCell(root)) out.add(ITrainsCategory.ENDFACE_25G);
        if (isMarkingSurfaceRoot(root)) {
            SignageCellData.VehicleMarkingPanel panel = readMarkingPanelOrDefault(root);
            if (panel.hasAnyMarkingText()) {
                out.add(ITrainsCategory.MODERN_MARKING);
            }
            int slots = Math.min(2, markingSlots(root.blockId()));
            for (int slot = 0; slot < slots; slot++) {
                if (!panel.label(slot).text().isBlank()) {
                    out.add(ITrainsCategory.PANEL_TEXT);
                    break;
                }
            }
        }
        if (isElectronicNumberCell(root)) {
            out.add(ITrainsCategory.ELECTRONIC_NUMBER);
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    // =========================================================================
    // Public Scan API
    // =========================================================================

    /**
     * Scans a carriage (static when {@code runningBogeys} is null/empty, running otherwise) with
     * default clicked cell and optional Z0 {@link PanelFramework}.
     */
    public static ScanOutput scan(
            List<TypedCellSnapshot> cells,
            List<BogeyDefinition> runningBogeys,
            boolean alongX,
            PanelFramework framework) {
        boolean running = runningBogeys != null && !runningBogeys.isEmpty();
        return scan(cells, null, running, runningBogeys, null, alongX, null, framework);
    }

    /** Convenience static-carriage scan entrypoint for {@code ITrainsService}. */
    public static ScanOutput scanStatic(
            List<TypedCellSnapshot> cells,
            Cell clickedCell,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework) {
        ITrainsSnapshot.CarriageStructure st = measureStructure(cells, false);
        return scan(cells, clickedCell, false, List.of(), null, st.alongX(), bogeyRegistry, framework);
    }

    /** Convenience running-carriage scan entrypoint aligned with {@link CarriageDefinition} bogeys and floor height. */
    public static ScanOutput scanRunning(
            List<TypedCellSnapshot> cells,
            Cell clickedCell,
            CarriageDefinition carriageDefinition,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework) {
        return scanRunning(cells, clickedCell, carriageDefinition, bogeyRegistry, framework, RenderPose.IDENTITY);
    }

    /** Convenience running-carriage scan entrypoint with optional carriage world {@link RenderPose}. */
    public static ScanOutput scanRunning(
            List<TypedCellSnapshot> cells,
            Cell clickedCell,
            CarriageDefinition carriageDefinition,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework,
            RenderPose worldPose) {
        ITrainsSnapshot.CarriageStructure st = measureStructure(cells, true);
        List<BogeyDefinition> bogeys = carriageDefinition == null ? List.of() : carriageDefinition.baseBogeys();
        Integer floorHeight = carriageDefinition == null ? null : carriageDefinition.floorHeight();
        return scan(cells, clickedCell, true, bogeys, floorHeight, st.alongX(), bogeyRegistry, framework, worldPose);
    }

    /**
     * Full canonical pure-Java scanner covering all 11 built-in iTrains categories plus registered
     * Z0 {@link PanelFramework} extra facets.
     */
    public static ScanOutput scan(
            List<TypedCellSnapshot> cells,
            Cell clickedCell,
            boolean running,
            List<BogeyDefinition> runningBogeys,
            Integer runningFloorHeight,
            boolean alongX,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework) {
        return scan(cells, clickedCell, running, runningBogeys, runningFloorHeight, alongX, bogeyRegistry, framework,
                RenderPose.IDENTITY);
    }

    /**
     * Full canonical pure-Java scanner covering all 11 built-in iTrains categories plus registered
     * Z0 {@link PanelFramework} extra facets, with an optional carriage world {@link RenderPose}.
     */
    public static ScanOutput scan(
            List<TypedCellSnapshot> cells,
            Cell clickedCell,
            boolean running,
            List<BogeyDefinition> runningBogeys,
            Integer runningFloorHeight,
            boolean alongX,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework,
            RenderPose worldPose) {
        List<TypedCellSnapshot> cleanCells = normalizeCells(cells);
        ITrainsSnapshot.CarriageStructure structure = measureStructure(cleanCells, running);
        boolean effectiveAlongX = structure.scannedBlocks() > 0 ? structure.alongX() : alongX;

        CollectedTargets targets = collectTargets(cleanCells, clickedCell, running, runningBogeys, bogeyRegistry);

        CarriageTypeData carriageType = readCarriageType(targets);
        LacqueredBoardData lacqueredBoard = readLacqueredBoard(targets);
        CarriageNoData carriageNo = readCarriageNo(targets);
        TrainSpeedData trainSpeed = readTrainSpeed(targets);
        ModernMarkingData modernMarking = readModernMarking(targets);
        PanelTextData panelText = readPanelText(targets);
        ElectronicNumberData electronicNumber = readElectronicNumber(targets);
        HeadNumberData headNumber = readHeadNumber(targets);
        EndFace25gData endFace25g = readEndFace25g(targets);
        AppearanceData appearance = readAppearance(targets);
        BogeyData bogey = readBogeys(targets, clickedCell, running, runningFloorHeight, effectiveAlongX, worldPose);

        ITrainsTemplateModel model = new ITrainsTemplateModel(
                carriageType, lacqueredBoard, carriageNo, trainSpeed,
                modernMarking, panelText, electronicNumber, headNumber,
                endFace25g, appearance, bogey
        );

        // Z0 PanelFramework extra facets (hidden / count == 0 when none registered or none hit)
        List<ITrainsSnapshot.ExtraFacetSnapshot> extraSnapshots = List.of();
        Map<String, Map<String, String>> extraMap = Map.of();
        int extraHits = 0;
        if (framework != null && framework.hasRegisteredFacets() && !cleanCells.isEmpty()) {
            List<PanelFacet.FacetScan> scannedFacets = framework.scanFacets(toCellViews(cleanCells));
            if (!scannedFacets.isEmpty()) {
                List<ITrainsSnapshot.ExtraFacetSnapshot> snapList = new ArrayList<>(scannedFacets.size());
                Map<String, Map<String, String>> valuesMap = new LinkedHashMap<>(scannedFacets.size());
                for (PanelFacet.FacetScan fs : scannedFacets) {
                    ITrainsSnapshot.ExtraFacetSnapshot extra = new ITrainsSnapshot.ExtraFacetSnapshot(
                            fs.facetId(), fs.displayKey(), fs.hitCount(), fs.values());
                    snapList.add(extra);
                    valuesMap.put(extra.facetId(), extra.values());
                    extraHits += extra.hitCount();
                }
                extraSnapshots = List.copyOf(snapList);
                extraMap = Collections.unmodifiableMap(valuesMap);
            }
        }

        ITrainsSnapshot.TargetCounts counts = new ITrainsSnapshot.TargetCounts(
                targets.carriageTypes.size(),
                targets.lacqueredBoards.size(),
                targets.carriageNos.size(),
                targets.trainSpeeds.size(),
                targets.modernMarkings.size(),
                targets.panelTextSlots.size(),
                targets.electronicNumbers.size(),
                targets.crh2Heads.size(),
                targets.ss7dHeads.size(),
                targets.endFace25g.size(),
                targets.mid25z.size(),
                targets.window25z.size(),
                targets.ss7dCarports.size(),
                targets.bogeys.size(),
                extraHits
        );

        List<Cell> bogeyMountCells = new ArrayList<>(targets.bogeys.size());
        List<Cell> bogeyOwnerCells = new ArrayList<>(targets.bogeys.size());
        for (ResolvedBogeyTarget bt : targets.bogeys) {
            bogeyMountCells.add(bt.mountCell);
            bogeyOwnerCells.add(bt.ownerCell);
        }

        return new ScanOutput(
                counts,
                model,
                extraSnapshots,
                extraMap,
                bogeyMountCells,
                bogeyOwnerCells,
                structure
        );
    }

    // =========================================================================
    // Public Plan-Apply API
    // =========================================================================

    /**
     * Plans strong-typed {@link TypedCellPatch}es for selected categories in {@code mask}
     * (static when {@code runningBogeys} is null/empty, running otherwise).
     */
    public static ApplyPlan planApply(
            List<TypedCellSnapshot> cells,
            ITrainsTemplateModel draft,
            int mask,
            Map<String, Map<String, String>> extraDraft,
            List<BogeyDefinition> runningBogeys,
            boolean alongX,
            PanelFramework framework) {
        boolean running = runningBogeys != null && !runningBogeys.isEmpty();
        return planApply(cells, null, running, draft, mask, extraDraft, runningBogeys, null, alongX, null, framework);
    }

    /** Convenience static-carriage apply planner for {@code ITrainsService}. */
    public static ApplyPlan planApplyStatic(
            List<TypedCellSnapshot> cells,
            Cell clickedCell,
            ITrainsTemplateModel draft,
            int mask,
            Map<String, Map<String, String>> extraDraft,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework) {
        ITrainsSnapshot.CarriageStructure st = measureStructure(cells, false);
        return planApply(cells, clickedCell, false, draft, mask, extraDraft, List.of(), null,
                st.alongX(), bogeyRegistry, framework);
    }

    /** Convenience running-carriage apply planner aligned with {@link CarriageDefinition}. */
    public static ApplyPlan planApplyRunning(
            List<TypedCellSnapshot> cells,
            Cell clickedCell,
            CarriageDefinition carriageDefinition,
            ITrainsTemplateModel draft,
            int mask,
            Map<String, Map<String, String>> extraDraft,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework) {
        ITrainsSnapshot.CarriageStructure st = measureStructure(cells, true);
        List<BogeyDefinition> bogeys = carriageDefinition == null ? List.of() : carriageDefinition.baseBogeys();
        Integer floorHeight = carriageDefinition == null ? null : carriageDefinition.floorHeight();
        return planApply(cells, clickedCell, true, draft, mask, extraDraft, bogeys, floorHeight,
                st.alongX(), bogeyRegistry, framework);
    }

    /**
     * Full canonical pure-Java apply planner producing conflict-free merged {@link TypedCellPatch}es
     * across all enabled built-in categories and registered Z0 {@link PanelFramework} addon facets.
     */
    public static ApplyPlan planApply(
            List<TypedCellSnapshot> cells,
            Cell clickedCell,
            boolean running,
            ITrainsTemplateModel rawDraft,
            int mask,
            Map<String, Map<String, String>> extraDraft,
            List<BogeyDefinition> runningBogeys,
            Integer runningFloorHeight,
            boolean alongX,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework) {
        int cleanMask = mask & ITrainsCategory.ALL_MASK;
        List<TypedCellSnapshot> cleanCells = normalizeCells(cells);
        if (cleanMask == 0 || cleanCells.isEmpty()) {
            return ApplyPlan.EMPTY;
        }

        ITrainsTemplateModel draft = (rawDraft == null ? ITrainsTemplateModel.DEFAULT : rawDraft).sanitized();
        CollectedTargets targets = collectTargets(cleanCells, clickedCell, running, runningBogeys, bogeyRegistry);

        // Per-cell working accumulator so multiple categories targeting the same cell
        // (e.g. ModernMarking + PanelText + ElectronicNumber, or HeadNumber + Bogey on crh2a_head)
        // compose cleanly without overwriting each other.
        Map<Cell, WorkingCell> working = new LinkedHashMap<>();
        int appliedCategories = 0;

        // 1. CARRIAGE_TYPE (bit 0)
        if (ITrainsCategory.CARRIAGE_TYPE.inMask(cleanMask) && !targets.carriageTypes.isEmpty()) {
            CarriageTypeData cfg = draft.carriageType();
            boolean catMutated = false;
            for (TypedCellSnapshot snap : targets.carriageTypes) {
                WorkingCell wc = workingCell(working, snap);
                SignageCellData.CarriageTypeSign nextPayload =
                        new SignageCellData.CarriageTypeSign(cfg.toFieldsList(), cfg.color());
                boolean cellChanged = wc.setPayload(nextPayload);
                if (cfg.applyMirror() && TRAIN_BOTTOM_PANEL_BLOCK.equals(snap.blockId())) {
                    cellChanged |= wc.setProperty("open", Boolean.toString(cfg.mirror()));
                }
                cellChanged |= wc.clearNonStickersIfPresent();
                if (cellChanged) catMutated = true;
            }
            if (catMutated) appliedCategories++;
        }

        // 2. LACQUERED_BOARD (bit 1) — AMEND-4: applyXOffset gated strictly to !running
        if (ITrainsCategory.LACQUERED_BOARD.inMask(cleanMask) && !targets.lacqueredBoards.isEmpty()) {
            LacqueredBoardData cfg = draft.lacqueredBoard();
            String[] msgs = cfg.toMessages();
            boolean catMutated = false;
            for (TypedCellSnapshot snap : targets.lacqueredBoards) {
                WorkingCell wc = workingCell(working, snap);
                SignageCellData.LacqueredBoard cur = wc.payloadAs(SignageCellData.LacqueredBoard.class)
                        .orElse(SignageCellData.LacqueredBoard.DEFAULT);
                List<String> nextMsgs = new ArrayList<>(SignageCellData.LacqueredBoard.SLOT_COUNT);
                for (int i = 0; i < SignageCellData.LacqueredBoard.SLOT_COUNT; i++) {
                    nextMsgs.add(i < msgs.length ? msgs[i] : cur.messages().get(i));
                }
                double nextXOffset = (!running && cfg.applyXOffset()) ? cfg.xOffset() : cur.xOffset();
                SignageCellData.LacqueredBoard nextPayload = new SignageCellData.LacqueredBoard(
                        cur.boardType(), nextMsgs, nextXOffset,
                        cfg.beltColor(), cfg.textColor(), cfg.pinyinColor());
                boolean cellChanged = wc.setPayload(nextPayload);
                cellChanged |= wc.clearNonStickersIfPresent();
                if (cellChanged) catMutated = true;
            }
            if (catMutated) appliedCategories++;
        }

        // 3. CARRIAGE_NO (bit 2) — P1-1.2 BE leftSide + AMEND-4: applySide gated strictly to !running
        if (ITrainsCategory.CARRIAGE_NO.inMask(cleanMask) && !targets.carriageNos.isEmpty()) {
            CarriageNoData cfg = draft.carriageNo();
            boolean catMutated = false;
            for (TypedCellSnapshot snap : targets.carriageNos) {
                WorkingCell wc = workingCell(working, snap);
                SignageCellData.CarriageNoSign cur = wc.payloadAs(SignageCellData.CarriageNoSign.class)
                        .orElse(SignageCellData.CarriageNoSign.DEFAULT);
                boolean nextLeft = (!running && cfg.applySide()) ? cfg.leftSide() : cur.leftSide();
                SignageCellData.CarriageNoSign nextPayload = new SignageCellData.CarriageNoSign(
                        cfg.message(), nextLeft, cfg.color());
                boolean cellChanged = wc.setPayload(nextPayload);
                cellChanged |= wc.clearNonStickersIfPresent();
                if (cellChanged) catMutated = true;
            }
            if (catMutated) appliedCategories++;
        }

        // 4. TRAIN_SPEED (bit 3) — AMEND-4: applyLayout gated strictly to !running
        if (ITrainsCategory.TRAIN_SPEED.inMask(cleanMask) && !targets.trainSpeeds.isEmpty()) {
            TrainSpeedData cfg = draft.trainSpeed();
            boolean catMutated = false;
            for (TypedCellSnapshot snap : targets.trainSpeeds) {
                WorkingCell wc = workingCell(working, snap);
                SignageCellData.TrainSpeedSign cur = wc.payloadAs(SignageCellData.TrainSpeedSign.class)
                        .orElse(SignageCellData.TrainSpeedSign.DEFAULT);
                float nextXOff = (!running && cfg.applyLayout()) ? cfg.xOffset() : cur.xOffset();
                float nextYOff = (!running && cfg.applyLayout()) ? cfg.yOffset() : cur.yOffset();
                boolean nextXRev = (!running && cfg.applyLayout()) ? cfg.xRevert() : cur.xRevert();
                boolean nextYRev = (!running && cfg.applyLayout()) ? cfg.yRevert() : cur.yRevert();
                SignageCellData.TrainSpeedSign nextPayload = new SignageCellData.TrainSpeedSign(
                        cfg.content(), cfg.color(), nextXOff, nextYOff, nextXRev, nextYRev);
                boolean cellChanged = wc.setPayload(nextPayload);
                cellChanged |= wc.clearNonStickersIfPresent();
                if (cellChanged) catMutated = true;
            }
            if (catMutated) appliedCategories++;
        }

        // 5. MODERN_MARKING (bit 4) — AMEND-4: never auto-converts legacy panels, falls back only to clickedModernRoot
        if (ITrainsCategory.MODERN_MARKING.inMask(cleanMask) && !targets.modernMarkings.isEmpty()) {
            ModernMarkingData cfg = draft.modernMarking();
            // The editor reads its side from the first panel. Apply a change relative to each panel's own side.
            var reference = readMarkingPanelOrDefault(targets.modernMarkings.get(0));
            boolean flipDescriptionSide = cfg.descriptionLeft() != reference.descriptionLeft();
            boolean catMutated = false;
            for (TypedCellSnapshot snap : targets.modernMarkings) {
                WorkingCell wc = workingCell(working, snap);
                SignageCellData.VehicleMarkingPanel cur = wc.payloadAs(SignageCellData.VehicleMarkingPanel.class)
                        .orElseGet(() -> defaultMarkingPanel(snap.blockId()));
                SignageCellData.MarkingStyle nextStyle = cfg.type25zMode()
                        ? SignageCellData.MarkingStyle.SERIES_25
                        : SignageCellData.MarkingStyle.EMU_3;
                List<String> nextEmuFields = cfg.toLegacyFieldsList();
                List<String> nextS25Fields = cfg.to25zFieldsList();
                SignageCellData.VehicleMarkingPanel nextPayload = new SignageCellData.VehicleMarkingPanel(
                        cur.carriageNumber(),
                        nextEmuFields,
                        nextS25Fields,
                        nextStyle,
                        cfg.color(),
                        flipDescriptionSide ? !cur.descriptionLeft() : cur.descriptionLeft(),
                        cur.markingSlot(),
                        cur.harmony0(),
                        cur.harmony1(),
                        cur.label0(),
                        cur.label1()
                );
                boolean cellChanged = wc.setPayload(nextPayload);
                cellChanged |= wc.clearNonStickersIfPresent();
                if (cellChanged) catMutated = true;
            }
            if (catMutated) appliedCategories++;
        }

        // 6. PANEL_TEXT (bit 5) — AMEND-4: skips blank draft & blank slot, preserves existing x/y verbatim
        if (ITrainsCategory.PANEL_TEXT.inMask(cleanMask) && !targets.panelTextSlots.isEmpty()) {
            PanelTextData cfg = draft.panelText();
            if (!cfg.text().isBlank()) {
                boolean catMutated = false;
                for (TextSlotRef ref : targets.panelTextSlots) {
                    WorkingCell wc = workingCell(working, ref.root);
                    SignageCellData.VehicleMarkingPanel cur = wc.payloadAs(SignageCellData.VehicleMarkingPanel.class)
                            .orElseGet(() -> defaultMarkingPanel(ref.root.blockId()));
                    SignageCellData.PanelTextRecord existing = cur.label(ref.slot);
                    if (existing.text().isBlank()) {
                        continue;
                    }
                    SignageCellData.PanelTextRecord updated = new SignageCellData.PanelTextRecord(
                            cfg.text(),
                            cfg.fontSize(),
                            existing.x(),
                            existing.y(),
                            cfg.font(),
                            cfg.spacing()
                    );
                    SignageCellData.PanelTextRecord nextLabel0 = ref.slot == 0 ? updated : cur.label0();
                    SignageCellData.PanelTextRecord nextLabel1 = ref.slot == 1 ? updated : cur.label1();
                    SignageCellData.VehicleMarkingPanel nextPayload = new SignageCellData.VehicleMarkingPanel(
                            cur.carriageNumber(),
                            cur.fields(),
                            cur.series25Fields(),
                            cur.markingStyle(),
                            cur.markingColor(),
                            cur.descriptionLeft(),
                            cur.markingSlot(),
                            cur.harmony0(),
                            cur.harmony1(),
                            nextLabel0,
                            nextLabel1
                    );
                    boolean cellChanged = wc.setPayload(nextPayload);
                    cellChanged |= wc.clearNonStickersIfPresent();
                    if (cellChanged) catMutated = true;
                }
                if (catMutated) appliedCategories++;
            }
        }

        // 7. ELECTRONIC_NUMBER (bit 6)
        if (ITrainsCategory.ELECTRONIC_NUMBER.inMask(cleanMask) && !targets.electronicNumbers.isEmpty()) {
            String number = draft.electronicNumber().carriageNumber();
            if (SignageCellData.isValidPassengerCarriageNumber(number)) {
                boolean catMutated = false;
                for (TypedCellSnapshot snap : targets.electronicNumbers) {
                    WorkingCell wc = workingCell(working, snap);
                    CellPayload nextPayload;
                    Optional<SignageCellData.VehicleMarkingPanel> curMarking =
                            wc.payloadAs(SignageCellData.VehicleMarkingPanel.class);
                    if (curMarking.isPresent()) {
                        SignageCellData.VehicleMarkingPanel cur = curMarking.get();
                        nextPayload = new SignageCellData.VehicleMarkingPanel(
                                number,
                                cur.fields(),
                                cur.series25Fields(),
                                cur.markingStyle(),
                                cur.markingColor(),
                                cur.descriptionLeft(),
                                cur.markingSlot(),
                                cur.harmony0(),
                                cur.harmony1(),
                                cur.label0(),
                                cur.label1()
                        );
                    } else if (isMarkingSurfaceBlock(snap.blockId()) || snap.markingSurface()) {
                        SignageCellData.VehicleMarkingPanel def = defaultMarkingPanel(snap.blockId());
                        nextPayload = new SignageCellData.VehicleMarkingPanel(
                                number,
                                def.fields(),
                                def.series25Fields(),
                                def.markingStyle(),
                                def.markingColor(),
                                def.descriptionLeft(),
                                def.markingSlot(),
                                def.harmony0(),
                                def.harmony1(),
                                def.label0(),
                                def.label1()
                        );
                    } else {
                        nextPayload = new SignageCellData.PassengerPanel(number);
                    }
                    boolean cellChanged = wc.setPayload(nextPayload);
                    cellChanged |= wc.clearNonStickersIfPresent();
                    if (cellChanged) catMutated = true;
                }
                if (catMutated) appliedCategories++;
            }
        }

        // 8. HEAD_NUMBER (bit 7) — CRH2A head number (preserving integrated bogey!) & SS7D 5-field head plate
        if (ITrainsCategory.HEAD_NUMBER.inMask(cleanMask)
                && (!targets.crh2Heads.isEmpty() || !targets.ss7dHeads.isEmpty())) {
            HeadNumberData cfg = draft.headNumber().sanitized();
            boolean catMutated = false;
            if (cfg.applyCrh2()) {
                for (TypedCellSnapshot snap : targets.crh2Heads) {
                    WorkingCell wc = workingCell(working, snap);
                    HeadCellData.Crh2Head cur = wc.payloadAs(HeadCellData.Crh2Head.class)
                            .orElseGet(() -> defaultCrh2Head(snap));
                    HeadCellData.Crh2Head nextPayload = cur.withNumber(cfg.crh2Number());
                    boolean cellChanged = wc.setPayload(nextPayload);
                    cellChanged |= wc.clearNonStickersIfPresent();
                    if (cellChanged) catMutated = true;
                }
            }
            if (cfg.applySs7d()
                    && ITrainsPresets.validSs7dDigits(cfg.ss7dDigits())
                    && ITrainsPresets.validSs7dUnit(cfg.ss7dBureau())
                    && ITrainsPresets.validSs7dUnit(cfg.ss7dDepot())) {
                for (TypedCellSnapshot snap : targets.ss7dHeads) {
                    WorkingCell wc = workingCell(working, snap);
                    HeadCellData.Ss7dHead nextPayload = new HeadCellData.Ss7dHead(
                            cfg.ss7dDigits(),
                            cfg.ss7dBureau(),
                            cfg.ss7dDepot(),
                            cfg.ss7dDepotVisible(),
                            cfg.ss7dSecondEnd()
                    );
                    boolean cellChanged = wc.setPayload(nextPayload);
                    cellChanged |= wc.clearNonStickersIfPresent();
                    if (cellChanged) catMutated = true;
                }
            }
            if (catMutated) appliedCategories++;
        }

        // 9. ENDFACE_25G (bit 8) — preserves adapter & rescueKnuckle on CouplerCellData
        if (ITrainsCategory.ENDFACE_25G.inMask(cleanMask) && !targets.endFace25g.isEmpty()) {
            EndFace25gData cfg = draft.endFace25g();
            boolean catMutated = false;
            for (int i = 0; i < targets.endFace25g.size(); i++) {
                TypedCellSnapshot snap = targets.endFace25g.get(i);
                WorkingCell wc = workingCell(working, snap);
                CouplerCellData cur = wc.payloadAs(CouplerCellData.class).orElse(CouplerCellData.EMPTY);
                CouplerCellData nextPayload = cur.withEndFace25g(cfg.toMarkingsData(i));
                boolean cellChanged = wc.setPayload(nextPayload);
                cellChanged |= wc.clearNonStickersIfPresent();
                if (cellChanged) catMutated = true;
            }
            if (catMutated) appliedCategories++;
        }

        // 10. APPEARANCE (bit 9) — 25Z mid (0..2), 25Z window (0..1), SS7D carport side (open)
        if (ITrainsCategory.APPEARANCE.inMask(cleanMask)) {
            AppearanceData cfg = draft.appearance();
            boolean catMutated = false;
            if (cfg.applyMid25z()) {
                String targetVal = Integer.toString(cfg.mid25zType());
                for (TypedCellSnapshot snap : targets.mid25z) {
                    if (workingCell(working, snap).setProperty("type", targetVal)) {
                        catMutated = true;
                    }
                }
            }
            if (cfg.applyWindow25z()) {
                String targetVal = Integer.toString(cfg.window25zType());
                for (TypedCellSnapshot snap : targets.window25z) {
                    if (workingCell(working, snap).setProperty("type", targetVal)) {
                        catMutated = true;
                    }
                }
            }
            if (cfg.applySs7dCarport()) {
                String targetVal = Boolean.toString(cfg.ss7dCarportAlternate());
                for (TypedCellSnapshot snap : targets.ss7dCarports) {
                    if (snap.hasProperty("open") && workingCell(working, snap).setProperty("open", targetVal)) {
                        catMutated = true;
                    }
                }
            }
            if (catMutated) appliedCategories++;
        }

        // 11. BOGEY (bit 10) — standalone, floor attachment or legacy integrated head
        int prevFloorHeight = resolveCurrentFloorHeight(targets.bogeys, running, runningFloorHeight);
        int newFloorHeight = prevFloorHeight;
        boolean bogeysMutated = false;
        Map<Cell, BogeyEditDelta> bogeyDeltas = new LinkedHashMap<>();
        if (ITrainsCategory.BOGEY.inMask(cleanMask) && !targets.bogeys.isEmpty()) {
            BogeyData cfg = draft.bogey();
            int targetHeight = cfg.floorHeight();
            newFloorHeight = targetHeight;
            boolean heightChanged = targetHeight != prevFloorHeight;
            boolean catMutated = heightChanged;

            for (int i = 0; i < targets.bogeys.size(); i++) {
                ResolvedBogeyTarget bt = targets.bogeys.get(i);
                WorkingCell wc = workingCell(working, bt.ownerSnapshot);

                BogeyCellData prevBogey;
                HeadCellData.Crh2Head curHead = null;
                if (bt.fromCrh2Head) {
                    curHead = wc.payloadAs(HeadCellData.Crh2Head.class).orElseGet(() -> defaultCrh2Head(bt.ownerSnapshot));
                    prevBogey = curHead.bogey().withHeadMounted(true);
                } else {
                    prevBogey = bt.attachment != null ? bt.bogeyData
                            : wc.payloadAs(BogeyCellData.class).orElse(bt.bogeyData);
                }

                int prevCellHeight = prevBogey.floorHeight();
                int prevLong = prevBogey.longitudinal();
                boolean prevRev = prevBogey.reversed();
                int targetLong = i < cfg.entries().size() ? cfg.entries().get(i).longitudinal() : prevLong;
                if (running && bt.runningBogeyIndex < 0) {
                    targetLong = prevLong;
                }
                boolean targetRev = i < cfg.entries().size() ? cfg.entries().get(i).reversed() : prevRev;

                BogeyCellData nextBogey = prevBogey
                        .withFloorHeight(targetHeight)
                        .withLongitudinal(targetLong)
                        .withReversed(targetRev);

                boolean cellChanged = false;
                if (bt.fromCrh2Head) {
                    HeadCellData.Crh2Head nextHead = curHead.withBogey(true, nextBogey.withHeadMounted(true));
                    cellChanged = wc.setPayload(nextHead);
                } else if (bt.attachment != null) {
                    cellChanged = !prevBogey.equals(nextBogey);
                    if (cellChanged) {
                        wc.bogeyUpdate = AttachmentData.bogey(bt.attachment.withBogey(nextBogey));
                    }
                } else {
                    cellChanged = wc.setPayload(nextBogey);
                }

                if (cellChanged || targetHeight != prevCellHeight || targetLong != prevLong || targetRev != prevRev) {
                    bogeyDeltas.put(bt.ownerCell, new BogeyEditDelta(
                            bt.ownerCell,
                            bt.mountCell,
                            bt.runningBogeyIndex,
                            bt.xAxis,
                            prevLong,
                            targetLong,
                            prevRev,
                            targetRev,
                            bt.fromCrh2Head
                    ));
                    bogeysMutated = true;
                    catMutated = true;
                }
            }
            if (heightChanged) {
                bogeysMutated = true;
            }
            if (catMutated) {
                appliedCategories++;
            }
        }

        // Build per-cell merged TypedCellPatch map from built-in categories
        Map<Cell, TypedCellPatch> patchMap = new LinkedHashMap<>();
        boolean attachmentsMutated = false;
        for (WorkingCell wc : working.values()) {
            TypedCellPatch patch = wc.toPatchIfChanged();
            if (patch != null && !patch.isEmpty()) {
                patchMap.put(patch.cell(), patch);
                if (patch.hasAttachmentMutations()) {
                    attachmentsMutated = true;
                }
            }
        }

        // 12. EXTRA_FACETS (bit 11) — Z0 PanelFramework bridge
        if (ITrainsCategory.EXTRA_FACETS.inMask(cleanMask)
                && framework != null
                && framework.hasRegisteredFacets()
                && extraDraft != null
                && !extraDraft.isEmpty()) {
            PanelFramework.ApplyPlan extraPlan = framework.planApply(toCellViews(cleanCells), extraDraft);
            if (!extraPlan.isEmpty()) {
                boolean extraMutated = false;
                for (PanelFacet.CellMutation mut : extraPlan.mutations()) {
                    TypedCellPatch patch = toTypedCellPatch(mut);
                    if (patch.isEmpty()) continue;
                    TypedCellPatch existing = patchMap.get(patch.cell());
                    patchMap.put(patch.cell(), existing == null ? patch : existing.mergeWith(patch));
                    extraMutated = true;
                }
                if (extraPlan.attachmentsMutated()) {
                    attachmentsMutated = true;
                }
                if (extraMutated) {
                    appliedCategories++;
                }
            }
        }

        if (patchMap.isEmpty() && !bogeysMutated) {
            return ApplyPlan.EMPTY;
        }

        List<TypedCellPatch> patches = List.copyOf(patchMap.values());
        return new ApplyPlan(
                patches,
                appliedCategories,
                patches.size(),
                attachmentsMutated,
                bogeysMutated,
                prevFloorHeight,
                newFloorHeight,
                bogeyDeltas
        );
    }

    // =========================================================================
    // PanelFramework Bridge Conversions
    // =========================================================================

    public static PanelFacet.CellView toCellView(TypedCellSnapshot snap) {
        Objects.requireNonNull(snap, "snap");
        return new PanelFacet.CellView(
                snap.cell(),
                snap.toBlockStateData(),
                snap.attachments(),
                snap.markingSurface(),
                snap.passengerDisplay(),
                snap.localShapeBoxes()
        );
    }

    public static List<PanelFacet.CellView> toCellViews(List<TypedCellSnapshot> cells) {
        if (cells == null || cells.isEmpty()) {
            return List.of();
        }
        List<PanelFacet.CellView> views = new ArrayList<>(cells.size());
        for (TypedCellSnapshot snap : cells) {
            if (snap != null && !snap.isAir()) {
                views.add(toCellView(snap));
            }
        }
        return views.isEmpty() ? List.of() : List.copyOf(views);
    }

    public static TypedCellPatch toTypedCellPatch(PanelFacet.CellMutation mutation) {
        Objects.requireNonNull(mutation, "mutation");
        return new TypedCellPatch(
                mutation.cell(),
                mutation.propertyUpdates(),
                mutation.updatedPayload(),
                mutation.clearNonStickerAttachments(),
                mutation.attachmentUpserts(),
                mutation.attachmentRemovals()
        );
    }

    // =========================================================================
    // Target Discovery & Multi-Block Root Resolution
    // =========================================================================

    private record TextSlotRef(TypedCellSnapshot root, int slot) {}

    private static final class ResolvedBogeyTarget {
        final Cell ownerCell;
        final Cell mountCell;
        final TypedCellSnapshot ownerSnapshot;
        final BogeyCellData bogeyData;
        final boolean xAxis;
        final boolean fromCrh2Head;
        final BogeyAttachmentPayload attachment;
        int runningBogeyIndex = -1;

        ResolvedBogeyTarget(
                Cell ownerCell,
                Cell mountCell,
                TypedCellSnapshot ownerSnapshot,
                BogeyCellData bogeyData,
                boolean xAxis,
                boolean fromCrh2Head, BogeyAttachmentPayload attachment) {
            this.ownerCell = ownerCell;
            this.mountCell = mountCell;
            this.ownerSnapshot = ownerSnapshot;
            this.bogeyData = bogeyData;
            this.xAxis = xAxis;
            this.fromCrh2Head = fromCrh2Head;
            this.attachment = attachment;
        }
    }

    private static final class CollectedTargets {
        final List<TypedCellSnapshot> carriageTypes = new ArrayList<>();
        final List<TypedCellSnapshot> lacqueredBoards = new ArrayList<>();
        final List<TypedCellSnapshot> carriageNos = new ArrayList<>();
        final List<TypedCellSnapshot> trainSpeeds = new ArrayList<>();
        final List<TypedCellSnapshot> modernMarkings = new ArrayList<>();
        final List<TextSlotRef> panelTextSlots = new ArrayList<>();
        final List<TypedCellSnapshot> electronicNumbers = new ArrayList<>();
        final List<TypedCellSnapshot> crh2Heads = new ArrayList<>();
        final List<TypedCellSnapshot> ss7dHeads = new ArrayList<>();
        final List<TypedCellSnapshot> endFace25g = new ArrayList<>();
        final List<TypedCellSnapshot> mid25z = new ArrayList<>();
        final List<TypedCellSnapshot> window25z = new ArrayList<>();
        final List<TypedCellSnapshot> ss7dCarports = new ArrayList<>();
        final List<ResolvedBogeyTarget> bogeys = new ArrayList<>();
    }

    private static CollectedTargets collectTargets(
            List<TypedCellSnapshot> sortedCells,
            Cell clickedCell,
            boolean running,
            List<BogeyDefinition> runningBogeys,
            BogeyRegistry bogeyRegistry) {
        CollectedTargets out = new CollectedTargets();
        if (sortedCells.isEmpty()) {
            return out;
        }

        Map<Cell, TypedCellSnapshot> byCell = indexNonAirCells(sortedCells);
        Set<Cell> seenRoots = new LinkedHashSet<>();
        Map<Cell, ResolvedBogeyTarget> bogeysByOwner = new LinkedHashMap<>();

        boolean hasAnyCrh2HeadFloor = false;
        for (TypedCellSnapshot snap : sortedCells) {
            if (CRH2A_HEAD_FLOOR_BLOCK.equals(snap.blockId())) {
                hasAnyCrh2HeadFloor = true;
                break;
            }
        }

        Cell clickedModernRoot = resolveClickedModernRoot(clickedCell, byCell);

        for (TypedCellSnapshot snap : sortedCells) {
            BlockId rawId = snap.blockId();

            // Appearance blocks are evaluated per raw block cell (never deduplicated by root)
            if (PANEL_25Z_ORIGINAL_MID_BLOCK.equals(rawId)) {
                out.mid25z.add(snap);
            } else if (WINDOW_25Z_LEVEL_BLOCK.equals(rawId)) {
                out.window25z.add(snap);
            } else if (SS7D_CARPORT_SIDE_BLOCK.equals(rawId)) {
                out.ss7dCarports.add(snap);
            }

            // Check each mount before deduplicating the multi-block host.
            ResolvedBogeyTarget bogeyTarget = resolveBogeySupportAt(snap, byCell, bogeyRegistry);
            if (bogeyTarget != null) {
                bogeysByOwner.putIfAbsent(bogeyTarget.ownerCell, bogeyTarget);
            }

            // Deduplicate multi-block structures to their canonical root cell
            Cell rootCell = resolvePartRoot(snap, byCell);
            if (!seenRoots.add(rootCell)) {
                continue;
            }
            TypedCellSnapshot root = byCell.get(rootCell);
            if (root == null || root.isAir()) {
                continue;
            }

            if (isCarriageTypeCell(root)) {
                out.carriageTypes.add(root);
            } else if (isLacqueredBoardCell(root)) {
                out.lacqueredBoards.add(root);
            } else if (isCarriageNoCell(root)) {
                out.carriageNos.add(root);
            } else if (isTrainSpeedCell(root)) {
                out.trainSpeeds.add(root);
            } else if (isCrh2HeadCell(root)) {
                out.crh2Heads.add(root);
                // Fallback for minimal snapshots containing a crh2a_head with bogeyEnabled==true
                // without explicit crh2a_head_floor cells
                if (!hasAnyCrh2HeadFloor && !bogeysByOwner.containsKey(root.cell())) {
                    ResolvedBogeyTarget headBogey = resolveBogeyFromCrh2HeadRoot(root, byCell, false);
                    if (headBogey != null) {
                        bogeysByOwner.put(headBogey.ownerCell, headBogey);
                    }
                }
            } else if (isSs7dHeadCell(root)) {
                out.ss7dHeads.add(root);
            } else if (isEndFace25gCell(root)) {
                out.endFace25g.add(root);
            }

            // Modern vehicle markings & panel text slots (NEVER auto-converts legacy panels)
            if (isMarkingSurfaceRoot(root)) {
                SignageCellData.VehicleMarkingPanel panel = readMarkingPanelOrDefault(root);
                if (panel.hasAnyMarkingText()) {
                    out.modernMarkings.add(root);
                }
                int slots = Math.min(2, markingSlots(root.blockId()));
                for (int slot = 0; slot < slots; slot++) {
                    if (!panel.label(slot).text().isBlank()) {
                        out.panelTextSlots.add(new TextSlotRef(root, slot));
                    }
                }
            }

            // Electronic passenger carriage number display host
            if (isElectronicNumberCell(root)) {
                out.electronicNumbers.add(root);
            }
        }

        // AMEND-4 invariant: If no modern panel has markings yet, fall back ONLY to clickedModernRoot.
        if (out.modernMarkings.isEmpty() && clickedModernRoot != null && seenRoots.contains(clickedModernRoot)) {
            TypedCellSnapshot clickedSnap = byCell.get(clickedModernRoot);
            if (clickedSnap != null && isMarkingSurfaceRoot(clickedSnap)) {
                out.modernMarkings.add(clickedSnap);
            }
        }

        // Sort 25G end-faces deterministically by BOGEY_ORDER (X -> Z -> Y) for static parity
        if (!running && out.endFace25g.size() > 1) {
            out.endFace25g.sort(Comparator.comparing(TypedCellSnapshot::cell, BOGEY_ORDER));
        }

        // Order bogeys: align with runningBogeys when running (P0-2), otherwise BOGEY_ORDER (X -> Z -> Y)
        orderBogeyTargets(bogeysByOwner.values(), running, runningBogeys, out.bogeys);

        return out;
    }

    private static Cell resolveClickedModernRoot(Cell clickedCell, Map<Cell, TypedCellSnapshot> byCell) {
        if (clickedCell == null) {
            return null;
        }
        TypedCellSnapshot clicked = byCell.get(clickedCell);
        if (clicked == null || clicked.isAir()) {
            return null;
        }
        Cell rootCell = resolvePartRoot(clicked, byCell);
        TypedCellSnapshot root = byCell.get(rootCell);
        if (root != null && isMarkingSurfaceRoot(root)) {
            return rootCell;
        }
        return null;
    }

    private static Cell resolvePartRoot(TypedCellSnapshot snap, Map<Cell, TypedCellSnapshot> byCell) {
        Cell pos = snap.cell();
        BlockId id = snap.blockId();

        // 1. PartMemberBlock (vehicle_part_member)
        if (VEHICLE_PART_MEMBER_BLOCK.equals(id)
                || (snap.hasProperty("owner_x") && snap.hasProperty("owner_y") && snap.hasProperty("owner_z"))) {
            Optional<Cell> owner = snap.partOwnerCell();
            if (owner.isPresent() && byCell.containsKey(owner.get())) {
                return owner.get();
            }
        }

        // 2. CRH2A 45-part head floor
        if (CRH2A_HEAD_FLOOR_BLOCK.equals(id)) {
            int part = snap.intProperty("part", -1);
            Face facing = snap.horizontalFacing();
            if (HeadLayoutMath.isValidPart45(part) && facing != null) {
                Cell off = HeadLayoutMath.offset45(part, facing);
                Cell root = new Cell(pos.x() - off.x(), pos.y() - off.y(), pos.z() - off.z());
                TypedCellSnapshot owner = byCell.get(root);
                if (owner != null && isCrh2HeadCell(owner) && owner.horizontalFacing() == facing) {
                    return root;
                }
            }
        }

        // 3. SS7D / CRH1A 6-part head floor
        if (SS7D_HEAD_FLOOR_BLOCK.equals(id) || CRH1A_HEAD_FLOOR_BLOCK.equals(id)) {
            int part = snap.intProperty("part", -1);
            Face facing = snap.horizontalFacing();
            if (HeadLayoutMath.isValidPart6(part) && facing != null) {
                Cell off = HeadLayoutMath.offset6(part, facing);
                Cell root = new Cell(pos.x() - off.x(), pos.y() - off.y(), pos.z() - off.z());
                TypedCellSnapshot owner = byCell.get(root);
                BlockId expectedHead = SS7D_HEAD_FLOOR_BLOCK.equals(id) ? SS7D_HEAD_BLOCK : CRH1A_HEAD_BLOCK;
                if (owner != null && expectedHead.equals(owner.blockId()) && owner.horizontalFacing() == facing) {
                    return root;
                }
            }
        }

        // 4. Modular CRH2PartBlock / CRH2PanelBlock / CRH1PanelBlock / Carriage25GPanelBlock (part > 0 -> part == 0)
        int part = snap.intProperty("part", 0);
        if (part > 0) {
            Face facing = snap.horizontalFacing();
            if (facing != null) {
                boolean right = "right".equals(snap.properties().get("hinge"));
                Cell off = modularPartOffset(id, part, facing, right);
                if (off != null) {
                    Cell root = new Cell(pos.x() - off.x(), pos.y() - off.y(), pos.z() - off.z());
                    TypedCellSnapshot owner = byCell.get(root);
                    if (owner != null && id.equals(owner.blockId()) && owner.intProperty("part", 0) == 0) {
                        return root;
                    }
                }
            }
        }

        return pos;
    }

    private static Cell modularPartOffset(BlockId id, int part, Face facing, boolean right) {
        if (id == null || part < 0) return null;
        if (id.isHexie()) {
            PartCellLayoutCatalog.PartLayout layout = PartCellLayoutCatalog.load(id.path());
            if (part < layout.partCount()) {
                return layout.offset(part, facing, right);
            }
            // Deterministic fallback when crh2a_parts JSON resources are not on the test classpath
            List<Cell> fallbackCells = null;
            if (TWO_SLOT_MARKING_PANELS.contains(id)) {
                fallbackCells = FALLBACK_WIDE_WINDOW_CELLS;
            } else if (TWO_HIGH_ONE_WIDE_PANELS.contains(id)) {
                fallbackCells = FALLBACK_TWO_HIGH_CELLS;
            }
            if (fallbackCells != null && part < fallbackCells.size()) {
                Cell p = fallbackCells.get(part);
                if (right) {
                    p = new Cell(-p.x(), p.y(), p.z());
                }
                return PartCellLayoutCatalog.rotateCell(p, facing);
            }
        }
        return null;
    }

    private static ResolvedBogeyTarget resolveBogeySupportAt(
            TypedCellSnapshot snap, Map<Cell, TypedCellSnapshot> byCell, BogeyRegistry bogeyRegistry) {
        BlockId id = snap.blockId();

        // 1. Standalone bogey block (built-in 16, registered addon, or explicit BogeyCellData payload)
        if (isStandaloneBogeyCell(snap, bogeyRegistry)) {
            BogeyCellData raw = snap.payloadAs(BogeyCellData.class)
                    .orElseGet(() -> defaultStandaloneBogeyData(snap, bogeyRegistry));
            boolean headMounted = snap.booleanProperty("head_mounted", raw.headMounted());
            BogeyCellData data = raw.headMounted() == headMounted ? raw : raw.withHeadMounted(headMounted);
            boolean xAxis = "x".equals(snap.propertyOrDefault("axis", "z"));
            return new ResolvedBogeyTarget(snap.cell(), snap.cell(), snap, data, xAxis, false, null);
        }

        BogeyAttachmentPayload attached = BogeySupportResolver.findBogeyAttachment(snap.attachments());
        if (attached != null) {
            return new ResolvedBogeyTarget(snap.cell(), snap.cell(), snap,
                    attached.bogey(), attached.xAxis(), false, attached);
        }

        // 2. CRH2A integrated head bogey via crh2a_head_floor (part == 17)
        if (CRH2A_HEAD_FLOOR_BLOCK.equals(id) && snap.intProperty("part", -1) == BogeySupportResolver.CRH2A_BOGEY_PART) {
            Face floorFacing = snap.horizontalFacing();
            if (floorFacing == null) {
                return null;
            }
            Cell rootCell = BogeySupportResolver.crh2aHeadRootFromMount(snap.cell(), floorFacing);
            TypedCellSnapshot owner = byCell.get(rootCell);
            if (owner == null || !isCrh2HeadCell(owner) || owner.horizontalFacing() != floorFacing) {
                return null;
            }
            if (!BogeySupportResolver.crh2aHeadMountCell(rootCell, floorFacing).equals(snap.cell())) {
                return null;
            }
            Optional<HeadCellData.Crh2Head> headOpt = owner.payloadAs(HeadCellData.Crh2Head.class);
            if (headOpt.isEmpty() || !headOpt.get().bogeyEnabled()) {
                return null;
            }
            BogeyCellData bogeyData = headOpt.get().bogey().withHeadMounted(true);
            return new ResolvedBogeyTarget(
                    rootCell, snap.cell(), owner, bogeyData, BogeyTuning.isXAxis(floorFacing), true, null);
        }

        return null;
    }

    private static ResolvedBogeyTarget resolveBogeyFromCrh2HeadRoot(
            TypedCellSnapshot owner, Map<Cell, TypedCellSnapshot> byCell, boolean requireFloorCell) {
        Optional<HeadCellData.Crh2Head> headOpt = owner.payloadAs(HeadCellData.Crh2Head.class);
        if (headOpt.isEmpty() || !headOpt.get().bogeyEnabled()) {
            return null;
        }
        Face rootFacing = owner.horizontalFacing();
        Face normalizedFacing = rootFacing == null ? Face.NORTH : rootFacing;
        Cell mountCell = rootFacing != null
                ? BogeySupportResolver.crh2aHeadMountCell(owner.cell(), rootFacing)
                : owner.cell();
        if (requireFloorCell) {
            TypedCellSnapshot floor = byCell.get(mountCell);
            if (floor == null || !CRH2A_HEAD_FLOOR_BLOCK.equals(floor.blockId())
                    || floor.intProperty("part", -1) != BogeySupportResolver.CRH2A_BOGEY_PART
                    || floor.horizontalFacing() != rootFacing) {
                return null;
            }
        }
        BogeyCellData bogeyData = headOpt.get().bogey().withHeadMounted(true);
        return new ResolvedBogeyTarget(
                owner.cell(), mountCell, owner, bogeyData, BogeyTuning.isXAxis(normalizedFacing), true, null);
    }

    private static void orderBogeyTargets(
            Collection<ResolvedBogeyTarget> rawTargets,
            boolean running,
            List<BogeyDefinition> runningBogeys,
            List<ResolvedBogeyTarget> outOrdered) {
        if (rawTargets.isEmpty()) {
            return;
        }
        List<ResolvedBogeyTarget> sorted = new ArrayList<>(rawTargets);
        sorted.sort(Comparator.comparing(t -> t.mountCell, BOGEY_ORDER));

        if (running && runningBogeys != null && !runningBogeys.isEmpty()) {
            boolean[] claimed = new boolean[sorted.size()];
            for (int defIdx = 0; defIdx < runningBogeys.size() && outOrdered.size() < BogeyData.MAX_BOGEYS; defIdx++) {
                BogeyDefinition def = runningBogeys.get(defIdx);
                if (def == null) continue;
                int matchedIdx = findMatchingBogeyTarget(def, sorted, claimed);
                if (matchedIdx >= 0) {
                    claimed[matchedIdx] = true;
                    ResolvedBogeyTarget target = sorted.get(matchedIdx);
                    target.runningBogeyIndex = defIdx;
                    outOrdered.add(target);
                }
            }
            // Append any remaining discovered bogeys deterministically up to MAX_BOGEYS
            for (int i = 0; i < sorted.size() && outOrdered.size() < BogeyData.MAX_BOGEYS; i++) {
                if (!claimed[i]) {
                    outOrdered.add(sorted.get(i));
                }
            }
            return;
        }

        int cap = Math.min(BogeyData.MAX_BOGEYS, sorted.size());
        for (int i = 0; i < cap; i++) {
            outOrdered.add(sorted.get(i));
        }
    }

    /**
     * Deterministically matches one {@link BogeyDefinition} in {@link CarriageDefinition#baseBogeys()}
     * to its closest unclaimed discovered bogey support, mirroring {@link BogeySupportResolver#matchBogeyIndex}
     * (testing centered+displaced, origin+displaced, centered, and origin coordinates in strict tiers).
     */
    private static int findMatchingBogeyTarget(
            BogeyDefinition def, List<ResolvedBogeyTarget> candidates, boolean[] claimed) {
        Point3 bp = def.mount().bodyPoint();
        double tolSq = BogeySupportResolver.MATCH_TOLERANCE_BLOCKS * BogeySupportResolver.MATCH_TOLERANCE_BLOCKS;

        // Tier 1: centered + longitudinal displacement
        int hit = findNearestUnclaimed(bp, candidates, claimed, true, true, tolSq);
        if (hit >= 0) return hit;

        // Tier 2: integer-origin + longitudinal displacement
        hit = findNearestUnclaimed(bp, candidates, claimed, false, true, tolSq);
        if (hit >= 0) return hit;

        // Tier 3: centered without longitudinal displacement
        hit = findNearestUnclaimed(bp, candidates, claimed, true, false, tolSq);
        if (hit >= 0) return hit;

        // Tier 4: integer-origin without longitudinal displacement
        hit = findNearestUnclaimed(bp, candidates, claimed, false, false, tolSq);
        if (hit >= 0) return hit;

        // Tier 5: relaxed nearest match within 1.5 blocks (handles slightly shifted mounts)
        return findNearestUnclaimed(bp, candidates, claimed, true, true, 2.25);
    }

    private static int findNearestUnclaimed(
            Point3 bp,
            List<ResolvedBogeyTarget> candidates,
            boolean[] claimed,
            boolean centered,
            boolean displaced,
            double maxDistSq) {
        int bestIdx = -1;
        double bestDistSq = Double.POSITIVE_INFINITY;
        double bestDy = Double.POSITIVE_INFINITY;
        double half = centered ? 0.5 : 0.0;

        for (int i = 0; i < candidates.size(); i++) {
            if (claimed[i]) continue;
            ResolvedBogeyTarget cand = candidates.get(i);
            Cell m = cand.mountCell;
            double dispX = 0.0;
            double dispZ = 0.0;
            if (displaced) {
                Point3 d = BogeyTuning.longitudinalDisplacement(cand.xAxis, cand.bogeyData.longitudinal());
                dispX = d.x();
                dispZ = d.z();
            }
            double tx = m.x() + half + dispX;
            double ty = m.y() + half;
            double tz = m.z() + half + dispZ;
            double dx = bp.x() - tx;
            double dz = bp.z() - tz;
            double distSq = dx * dx + dz * dz;
            if (distSq > maxDistSq + 1e-9) continue;
            double dy = Math.abs(bp.y() - ty);
            if (bestIdx < 0
                    || distSq < bestDistSq - 1e-9
                    || (Math.abs(distSq - bestDistSq) <= 1e-9 && dy < bestDy - 1e-9)) {
                bestIdx = i;
                bestDistSq = distSq;
                bestDy = dy;
            }
        }
        return bestIdx;
    }

    // =========================================================================
    // Category Readers (Scan)
    // =========================================================================

    private static CarriageTypeData readCarriageType(CollectedTargets targets) {
        if (targets.carriageTypes.isEmpty()) return CarriageTypeData.DEFAULT;
        TypedCellSnapshot snap = targets.carriageTypes.get(0);
        SignageCellData.CarriageTypeSign sign = snap.payloadAs(SignageCellData.CarriageTypeSign.class)
                .orElse(SignageCellData.CarriageTypeSign.DEFAULT);
        List<String> f = sign.fields();
        return new CarriageTypeData(
                ITrainsPresets.stripPlaceholder(f.get(0), "XXX"),
                ITrainsPresets.stripPlaceholder(f.get(1), "XXXXXX"),
                ITrainsPresets.stripPlaceholder(f.get(2), "XX"),
                ITrainsPresets.stripPlaceholder(f.get(3), "XXX"),
                ITrainsPresets.stripPlaceholder(f.get(4), "XXXXXX"),
                sign.color(),
                false,
                TRAIN_BOTTOM_PANEL_BLOCK.equals(snap.blockId()) && snap.booleanProperty("open", false)
        );
    }

    private static LacqueredBoardData readLacqueredBoard(CollectedTargets targets) {
        if (targets.lacqueredBoards.isEmpty()) return LacqueredBoardData.DEFAULT;
        TypedCellSnapshot snap = targets.lacqueredBoards.get(0);
        SignageCellData.LacqueredBoard board = snap.payloadAs(SignageCellData.LacqueredBoard.class)
                .orElse(SignageCellData.LacqueredBoard.DEFAULT);
        List<String> m = board.messages();
        return new LacqueredBoardData(
                m.get(0), m.get(1), m.get(2), m.get(3), m.get(4), m.get(5),
                board.beltColor(),
                board.textColor(),
                board.pinyinColor(),
                false,
                board.xOffset()
        );
    }

    private static CarriageNoData readCarriageNo(CollectedTargets targets) {
        if (targets.carriageNos.isEmpty()) return CarriageNoData.DEFAULT;
        TypedCellSnapshot snap = targets.carriageNos.get(0);
        SignageCellData.CarriageNoSign sign = snap.payloadAs(SignageCellData.CarriageNoSign.class)
                .orElse(SignageCellData.CarriageNoSign.DEFAULT);
        // P1-1.2: authoritative BE leftSide boolean, NEVER blockstate "open"
        return new CarriageNoData(sign.message(), sign.color(), false, sign.leftSide());
    }

    private static TrainSpeedData readTrainSpeed(CollectedTargets targets) {
        if (targets.trainSpeeds.isEmpty()) return TrainSpeedData.DEFAULT;
        TypedCellSnapshot snap = targets.trainSpeeds.get(0);
        SignageCellData.TrainSpeedSign sign = snap.payloadAs(SignageCellData.TrainSpeedSign.class)
                .orElse(SignageCellData.TrainSpeedSign.DEFAULT);
        return new TrainSpeedData(
                sign.content(),
                sign.color(),
                false,
                sign.xOffset(),
                sign.yOffset(),
                sign.xRevert(),
                sign.yRevert()
        );
    }

    private static ModernMarkingData readModernMarking(CollectedTargets targets) {
        if (targets.modernMarkings.isEmpty()) return ModernMarkingData.DEFAULT;
        TypedCellSnapshot snap = targets.modernMarkings.get(0);
        SignageCellData.VehicleMarkingPanel panel = readMarkingPanelOrDefault(snap);
        List<String> emu = panel.fields();
        List<String> s25 = panel.series25Fields();
        SignageCellData.MarkingStyle style = panel.markingStyle();
        int color = panel.markingColor();
        if (!panel.hasAnyMarkingText()) {
            PanelMarkingProfile profile = PanelMarkingProfile.inferFromModelName(snap.blockId().path());
            style = profile.defaultStyle() == PanelMarkingStyle.SERIES_25
                    ? SignageCellData.MarkingStyle.SERIES_25
                    : SignageCellData.MarkingStyle.EMU_3;
            color = profile.defaultColor();
        }
        return new ModernMarkingData(
                style == SignageCellData.MarkingStyle.SERIES_25,
                s25.get(0), s25.get(1), s25.get(2), s25.get(3), s25.get(4),
                emu.get(0), emu.get(1), emu.get(2),
                color,
                panel.descriptionLeft()
        );
    }

    private static PanelTextData readPanelText(CollectedTargets targets) {
        if (targets.panelTextSlots.isEmpty()) return PanelTextData.DEFAULT;
        TextSlotRef ref = targets.panelTextSlots.get(0);
        SignageCellData.VehicleMarkingPanel panel = readMarkingPanelOrDefault(ref.root);
        SignageCellData.PanelTextRecord label = panel.label(ref.slot);
        return new PanelTextData(label.text(), label.size(), label.font(), label.spacing());
    }

    private static ElectronicNumberData readElectronicNumber(CollectedTargets targets) {
        if (targets.electronicNumbers.isEmpty()) return ElectronicNumberData.DEFAULT;
        TypedCellSnapshot snap = targets.electronicNumbers.get(0);
        Optional<SignageCellData.VehicleMarkingPanel> marking =
                snap.payloadAs(SignageCellData.VehicleMarkingPanel.class);
        if (marking.isPresent()) {
            return new ElectronicNumberData(marking.get().carriageNumber());
        }
        Optional<SignageCellData.PassengerPanel> panel =
                snap.payloadAs(SignageCellData.PassengerPanel.class);
        if (panel.isPresent()) {
            return new ElectronicNumberData(panel.get().carriageNumber());
        }
        return ElectronicNumberData.DEFAULT;
    }

    private static HeadNumberData readHeadNumber(CollectedTargets targets) {
        boolean hasCrh2 = !targets.crh2Heads.isEmpty();
        boolean hasSs7d = !targets.ss7dHeads.isEmpty();
        String crh2Num = "";
        if (hasCrh2) {
            crh2Num = targets.crh2Heads.get(0)
                    .payloadAs(HeadCellData.Crh2Head.class)
                    .map(HeadCellData.Crh2Head::number)
                    .orElse("");
        }
        String ss7dDigits = HeadNumberData.DEFAULT_SS7D_DIGITS;
        String ss7dBureau = "";
        String ss7dDepot = "";
        boolean ss7dDepotVisible = true;
        boolean ss7dSecondEnd = false;
        if (hasSs7d) {
            Optional<HeadCellData.Ss7dHead> headOpt = targets.ss7dHeads.get(0)
                    .payloadAs(HeadCellData.Ss7dHead.class);
            if (headOpt.isPresent()) {
                HeadCellData.Ss7dHead h = headOpt.get();
                ss7dDigits = h.digits();
                ss7dBureau = h.bureau();
                ss7dDepot = h.depot();
                ss7dDepotVisible = h.depotVisible();
                ss7dSecondEnd = h.secondEnd();
            }
        }
        return new HeadNumberData(
                hasCrh2, crh2Num,
                hasSs7d, ss7dDigits, ss7dBureau, ss7dDepot, ss7dDepotVisible, ss7dSecondEnd
        );
    }

    private static EndFace25gData readEndFace25g(CollectedTargets targets) {
        if (targets.endFace25g.isEmpty()) return EndFace25gData.DEFAULT;
        List<CouplerCellData.EndFace25gMarkingsData> list = new ArrayList<>(targets.endFace25g.size());
        for (TypedCellSnapshot snap : targets.endFace25g) {
            CouplerCellData.EndFace25gMarkingsData markings = snap.payloadAs(CouplerCellData.class)
                    .flatMap(CouplerCellData::endFace25g)
                    .orElse(null);
            list.add(markings);
        }
        return EndFace25gData.fromMarkingsData(list);
    }

    private static AppearanceData readAppearance(CollectedTargets targets) {
        int mid25zType = targets.mid25z.isEmpty() ? 0 : targets.mid25z.get(0).intProperty("type", 0);
        int window25zType = targets.window25z.isEmpty() ? 0 : targets.window25z.get(0).intProperty("type", 0);
        boolean ss7dCarportAlt = false;
        for (TypedCellSnapshot snap : targets.ss7dCarports) {
            if (snap.hasProperty("open")) {
                ss7dCarportAlt = snap.booleanProperty("open", false);
                break;
            }
        }
        return new AppearanceData(false, mid25zType, false, window25zType, false, ss7dCarportAlt);
    }

    private static BogeyData readBogeys(
            CollectedTargets targets,
            Cell clickedCell,
            boolean running,
            Integer runningFloorHeight,
            boolean alongX) {
        return readBogeys(targets, clickedCell, running, runningFloorHeight, alongX, RenderPose.IDENTITY);
    }

    private static BogeyData readBogeys(
            CollectedTargets targets,
            Cell clickedCell,
            boolean running,
            Integer runningFloorHeight,
            boolean alongX,
            RenderPose worldPose) {
        if (targets.bogeys.isEmpty()) return BogeyData.DEFAULT;
        int count = targets.bogeys.size();
        boolean transformWorld = running && worldPose != null && !RenderPose.IDENTITY.equals(worldPose);

        double[] coordX = new double[count];
        double[] coordZ = new double[count];
        double avgX = 0.0;
        double avgZ = 0.0;
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        int nearestIdx = -1;
        double bestDist = Double.MAX_VALUE;
        double secondDist = Double.MAX_VALUE;

        for (int i = 0; i < count; i++) {
            Cell pos = targets.bogeys.get(i).mountCell;
            double x;
            double z;
            if (transformWorld) {
                Vec worldCenter = worldPose.transformPoint(new Vec(pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5));
                x = worldCenter.x();
                z = worldCenter.z();
            } else {
                x = pos.x() + 0.5;
                z = pos.z() + 0.5;
            }
            coordX[i] = x;
            coordZ[i] = z;
            avgX += x;
            avgZ += z;
            if (x < minX) minX = x;
            if (x > maxX) maxX = x;
            if (z < minZ) minZ = z;
            if (z > maxZ) maxZ = z;
            if (clickedCell != null) {
                double dx = pos.x() - clickedCell.x();
                double dy = pos.y() - clickedCell.y();
                double dz = pos.z() - clickedCell.z();
                double distSq = dx * dx + dy * dy + dz * dz;
                if (distSq < bestDist) {
                    secondDist = bestDist;
                    bestDist = distSq;
                    nearestIdx = i;
                } else if (distSq < secondDist) {
                    secondDist = distSq;
                }
            }
        }
        avgX /= count;
        avgZ /= count;
        double spanX = maxX - minX;
        double spanZ = maxZ - minZ;
        boolean bogeysAlongX = spanX >= spanZ;
        boolean markNearest = clickedCell != null && count >= 2 && nearestIdx >= 0 && (secondDist - bestDist) > 1.0;

        int floorHeight = resolveCurrentFloorHeight(targets.bogeys, running, runningFloorHeight);
        List<BogeyEntryData> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ResolvedBogeyTarget bt = targets.bogeys.get(i);
            String sideKey = "";
            if (count >= 2) {
                if (bogeysAlongX) {
                    double dx = coordX[i] - avgX;
                    sideKey = dx < -0.5 ? "west" : (dx > 0.5 ? "east" : "center");
                } else {
                    double dz = coordZ[i] - avgZ;
                    sideKey = dz < -0.5 ? "north" : (dz > 0.5 ? "south" : "center");
                }
            }
            entries.add(new BogeyEntryData(
                    bt.bogeyData.longitudinal(),
                    bt.bogeyData.reversed(),
                    sideKey,
                    markNearest && i == nearestIdx
            ));
        }
        return new BogeyData(floorHeight, entries);
    }

    private static int resolveCurrentFloorHeight(
            List<ResolvedBogeyTarget> bogeys, boolean running, Integer runningFloorHeight) {
        if (running && runningFloorHeight != null) {
            return BogeyTuning.clampHeight(runningFloorHeight);
        }
        if (!bogeys.isEmpty()) {
            return bogeys.get(0).bogeyData.floorHeight();
        }
        return BogeyData.DEFAULT_HEIGHT;
    }

    // =========================================================================
    // Cell Predicates & Defaults
    // =========================================================================

    private static boolean isCarriageTypeCell(TypedCellSnapshot snap) {
        return TRAIN_BOTTOM_PANEL_BLOCK.equals(snap.blockId())
                || snap.payloadAs(SignageCellData.CarriageTypeSign.class).isPresent();
    }

    private static boolean isLacqueredBoardCell(TypedCellSnapshot snap) {
        return LAQUERED_BOARD_BLOCK.equals(snap.blockId())
                || snap.payloadAs(SignageCellData.LacqueredBoard.class).isPresent();
    }

    private static boolean isCarriageNoCell(TypedCellSnapshot snap) {
        return TRAIN_NO_BLOCK.equals(snap.blockId())
                || snap.payloadAs(SignageCellData.CarriageNoSign.class).isPresent();
    }

    private static boolean isTrainSpeedCell(TypedCellSnapshot snap) {
        return TRAIN_SPEED_BLOCK.equals(snap.blockId())
                || snap.payloadAs(SignageCellData.TrainSpeedSign.class).isPresent();
    }

    private static boolean isCrh2HeadCell(TypedCellSnapshot snap) {
        return CRH2A_HEAD_BLOCK.equals(snap.blockId())
                || BogeySupportResolver.CRH2A_PHYSICAL_HEAD_BLOCK.equals(snap.blockId())
                || snap.payloadAs(HeadCellData.Crh2Head.class).isPresent();
    }

    private static boolean isSs7dHeadCell(TypedCellSnapshot snap) {
        return SS7D_HEAD_BLOCK.equals(snap.blockId())
                || snap.payloadAs(HeadCellData.Ss7dHead.class).isPresent();
    }

    private static boolean isEndFace25gCell(TypedCellSnapshot snap) {
        return ENDFACE_25G_BLOCK.equals(snap.blockId());
    }

    private static boolean isMarkingSurfaceRoot(TypedCellSnapshot snap) {
        if (snap.intProperty("part", 0) != 0) {
            return false;
        }
        return snap.markingSurface()
                || isMarkingSurfaceBlock(snap.blockId())
                || snap.payloadAs(SignageCellData.VehicleMarkingPanel.class).isPresent();
    }

    private static boolean isElectronicNumberCell(TypedCellSnapshot snap) {
        if (snap.intProperty("part", 0) != 0) {
            return false;
        }
        boolean hostCapable = snap.passengerDisplay()
                || isMarkingSurfaceBlock(snap.blockId())
                || snap.payloadAs(SignageCellData.PassengerPanel.class).isPresent()
                || snap.payloadAs(SignageCellData.VehicleMarkingPanel.class).isPresent();
        if (!hostCapable) {
            return false;
        }
        String displays = snap.properties().get("displays");
        return displays != null && PanelDisplayLayout.fromName(displays).hasNumber();
    }

    private static boolean isStandaloneBogeyCell(TypedCellSnapshot snap, BogeyRegistry bogeyRegistry) {
        BlockId id = snap.blockId();
        if (id.isHexie() && BANNED_BOGEY_PATHS.contains(id.path())) {
            return false;
        }
        if (bogeyRegistry != null && bogeyRegistry.isBogeyBlock(id)) {
            return true;
        }
        if (BogeySupportResolver.isBuiltinBogeyBlock(id)) {
            return true;
        }
        return snap.payloadAs(BogeyCellData.class).isPresent();
    }

    static BogeyCellData defaultStandaloneBogeyData(TypedCellSnapshot snap, BogeyRegistry bogeyRegistry) {
        String typeId = "";
        if (bogeyRegistry != null) {
            Optional<BogeyType> found = bogeyRegistry.findByBlockId(snap.blockId());
            if (found.isPresent()) {
                typeId = found.get().id().toString();
            }
        }
        boolean headMounted = snap.booleanProperty("head_mounted", false);
        return new BogeyCellData(typeId, BogeyTuning.DEFAULT_HEIGHT, 0, false, headMounted, false);
    }

    static HeadCellData.Crh2Head defaultCrh2Head(TypedCellSnapshot snap) {
        Face facing = snap.horizontalFacing();
        return new HeadCellData.Crh2Head("", false, BogeyCellData.defaultHeadBogey(facing == null ? Face.NORTH : facing));
    }

    private static SignageCellData.VehicleMarkingPanel readMarkingPanelOrDefault(TypedCellSnapshot snap) {
        return snap.payloadAs(SignageCellData.VehicleMarkingPanel.class)
                .orElseGet(() -> defaultMarkingPanel(snap.blockId()));
    }

    private static SignageCellData.VehicleMarkingPanel defaultMarkingPanel(BlockId blockId) {
        PanelMarkingProfile profile = PanelMarkingProfile.inferFromModelName(blockId == null ? "" : blockId.path());
        SignageCellData.MarkingStyle style = profile.defaultStyle() == PanelMarkingStyle.SERIES_25
                ? SignageCellData.MarkingStyle.SERIES_25
                : SignageCellData.MarkingStyle.EMU_3;
        return new SignageCellData.VehicleMarkingPanel(
                "",
                List.of("", "", ""),
                List.of("", "", "", "", ""),
                style,
                profile.defaultColor(),
                false,
                0,
                0,
                0,
                SignageCellData.PanelTextRecord.EMPTY,
                SignageCellData.PanelTextRecord.EMPTY
        );
    }

    // =========================================================================
    // Working-Cell Patch Accumulator & Utilities
    // =========================================================================

    private static final class WorkingCell {
        final TypedCellSnapshot original;
        final Map<String, String> propUpdates = new LinkedHashMap<>();
        Optional<CellPayload> currentPayload;
        boolean payloadWritten;
        boolean clearedNonStickers;
        AttachmentData bogeyUpdate;

        WorkingCell(TypedCellSnapshot original) {
            this.original = original;
            this.currentPayload = original.payload();
        }

        <T extends CellPayload> Optional<T> payloadAs(Class<T> type) {
            return currentPayload.filter(type::isInstance).map(type::cast);
        }

        boolean setProperty(String key, String value) {
            String currentVal = propUpdates.containsKey(key)
                    ? propUpdates.get(key)
                    : original.properties().get(key);
            if (Objects.equals(currentVal, value)) {
                return false;
            }
            if (Objects.equals(original.properties().get(key), value)) {
                propUpdates.remove(key);
            } else {
                propUpdates.put(key, value);
            }
            return true;
        }

        boolean setPayload(CellPayload nextPayload) {
            Optional<CellPayload> wrapped = Optional.of(Objects.requireNonNull(nextPayload, "nextPayload"));
            if (wrapped.equals(currentPayload)) {
                return false;
            }
            currentPayload = wrapped;
            payloadWritten = !wrapped.equals(original.payload());
            return true;
        }

        boolean clearNonStickersIfPresent() {
            if (!original.hasNonStickerAttachments() || clearedNonStickers) {
                return false;
            }
            clearedNonStickers = true;
            return true;
        }

        TypedCellPatch toPatchIfChanged() {
            boolean propsChanged = !propUpdates.isEmpty();
            boolean payloadChanged = payloadWritten && !currentPayload.equals(original.payload());
            if (!propsChanged && !payloadChanged && !clearedNonStickers && bogeyUpdate == null) {
                return null;
            }
            return new TypedCellPatch(
                    original.cell(),
                    propsChanged ? propUpdates : Map.of(),
                    payloadChanged ? currentPayload : Optional.empty(),
                    clearedNonStickers,
                    bogeyUpdate == null ? List.of() : List.of(bogeyUpdate),
                    Set.of()
            );
        }
    }

    private static WorkingCell workingCell(Map<Cell, WorkingCell> map, TypedCellSnapshot snap) {
        return map.computeIfAbsent(snap.cell(), ignored -> new WorkingCell(snap));
    }

    private static List<TypedCellSnapshot> normalizeCells(List<TypedCellSnapshot> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Map<Cell, TypedCellSnapshot> dedup = new LinkedHashMap<>(raw.size());
        for (TypedCellSnapshot snap : raw) {
            if (snap == null || snap.isAir()) continue;
            dedup.putIfAbsent(snap.cell(), snap);
        }
        if (dedup.isEmpty()) {
            return List.of();
        }
        List<TypedCellSnapshot> sorted = new ArrayList<>(dedup.values());
        sorted.sort(Comparator.comparing(TypedCellSnapshot::cell, POS_ORDER));
        return sorted;
    }

    private static Map<Cell, TypedCellSnapshot> indexNonAirCells(List<TypedCellSnapshot> cells) {
        if (cells == null || cells.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Map<Cell, TypedCellSnapshot> map = new LinkedHashMap<>(cells.size());
        for (TypedCellSnapshot snap : cells) {
            if (snap != null && !snap.isAir()) {
                map.putIfAbsent(snap.cell(), snap);
            }
        }
        return map;
    }

    private static Map<String, Map<String, String>> copyExtraFacetsMap(Map<String, Map<String, String>> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Map<String, String>> out = new LinkedHashMap<>(raw.size());
        for (Map.Entry<String, Map<String, String>> entry : raw.entrySet()) {
            if (entry.getKey() == null) continue;
            Map<String, String> inner = entry.getValue();
            out.put(entry.getKey(), (inner == null || inner.isEmpty())
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(inner)));
        }
        return out.isEmpty() ? Map.of() : Collections.unmodifiableMap(out);
    }
}
