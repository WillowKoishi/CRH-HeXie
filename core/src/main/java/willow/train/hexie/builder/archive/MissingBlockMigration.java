package willow.train.hexie.builder.archive;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Pure-Java 17 port of {@code H:\hexie} {@code MissingBlockMigration} for {@code .crh} archives
 * and legacy world/snapshot imports.
 *
 * <p>Handles all four original migration responsibilities without any Minecraft or NBT dependency:
 * <ol>
 *   <li>Maps retired/renamed legacy block IDs cleanly ({@code crh2a_physical_head} &rarr;
 *       {@code crh2a_head}, {@code crh2a_physical_head_floor} &rarr; {@code crh2a_head_floor},
 *       {@code universal_coupler} &rarr; {@code general_janney_coupler}; retired blocks
 *       {@code test_driving_console}, {@code crh2a_physical_head_bogey}, {@code fake_df11g_bogey},
 *       {@code test_coupler}, {@code create_adjustable_semaphore}, {@code railx_create_*}, and
 *       unknown/unregistered blocks &rarr; {@link BlockStateData#AIR}).</li>
 *   <li>Restores missing legacy {@code hinge} properties on CRH2-family modular panels
 *       ({@code crh2a_panel_wide_window} &rarr; {@code "right"}, all other CRH2 panels &rarr;
 *       {@code "left"}) so pre-hinge geometry and proxy offsets stay intact.</li>
 *   <li>Restores missing legacy {@code occupied} properties to {@code "false"} on blocks that
 *       declare {@code LegacyPartLayout.OCCUPIED} so pre-layout builds remain single-root.</li>
 *   <li>Strips retired render/Simurail block-entity payloads cleanly without discarding live
 *       panel/head entities or unrelated block-entity payloads.</li>
 * </ol>
 *
 * <p>Every migration pass is strictly idempotent and non-mutating: unchanged inputs return the
 * exact original {@link BlockStateData} reference with {@code changed == false}.
 */
public final class MissingBlockMigration {
    public static final String BACKUP_ROOT_DIR = "hexie-backups";
    public static final String BACKUP_SUB_DIR = "missing-blocks";
    public static final String BACKUP_RELATIVE_DIR = BACKUP_ROOT_DIR + "/" + BACKUP_SUB_DIR + "/";
    public static final String BACKUP_FAILURE_MESSAGE =
            "Cannot back up carriage data before removing missing blocks";
    public static final String DEFAULT_BACKUP_EXTENSION = ".nbt";

    public static final String PROPERTY_HINGE = "hinge";
    public static final String PROPERTY_OCCUPIED = "occupied";
    public static final String HINGE_LEFT = "left";
    public static final String HINGE_RIGHT = "right";
    public static final String OCCUPIED_FALSE = "false";

    public static final String RETIRED_CRH2A_PART_BE_ID = "hexie:crh2a_part";
    public static final String RETIRED_CRH2A_HEAD_BE_ID = "hexie:crh2a_head";

    public static final String BLOCKS_KEY = "Blocks";
    public static final String SUPPORTS_KEY = "Supports";
    public static final String CHANGED_BLOCKS_KEY = "ChangedBlocks";
    public static final String ACTORS_KEY = "Actors";
    public static final List<String> PRUNABLE_POSITION_LIST_KEYS = List.of(ACTORS_KEY, CHANGED_BLOCKS_KEY);
    public static final List<String> STRUCTURE_CONTAINER_KEYS = List.of("Carriages", "WorkingState");

    public static final BlockId CRH2A_HEAD = BlockId.hexie("crh2a_head");
    public static final BlockId CRH2A_HEAD_FLOOR = BlockId.hexie("crh2a_head_floor");
    public static final BlockId GENERAL_JANNEY_COUPLER = BlockId.hexie("general_janney_coupler");
    public static final BlockId CRH2A_PANEL_WIDE_WINDOW = BlockId.hexie("crh2a_panel_wide_window");

    private static final int MAX_BACKUP_NAME_LENGTH = 64;
    private static volatile boolean simurailCompatEnabled;

    public static void setSimurailCompatEnabled(boolean enabled) {
        simurailCompatEnabled = enabled;
    }

    public static boolean isSimurailCompatEnabled() {
        return simurailCompatEnabled;
    }

    private static final Map<BlockId, BlockId> LEGACY_BLOCK_RENAMES = Map.of(
            BlockId.hexie("crh2a_physical_head"), CRH2A_HEAD,
            BlockId.hexie("crh2a_physical_head_floor"), CRH2A_HEAD_FLOOR,
            BlockId.hexie("universal_coupler"), GENERAL_JANNEY_COUPLER
    );

    private static final Set<String> RETIRED_TO_AIR_HEXIE_PATHS = Set.of(
            "test_driving_console",
            "crh2a_physical_head_bogey",
            "fake_df11g_bogey",
            "test_coupler",
            "create_adjustable_semaphore"
    );

    private static final Set<String> ALWAYS_RETIRED_BE_IDS = Set.of(
            "hexie:crh2a_physical_head_bogey",
            "hexie:test_driving_console",
            "hexie:test_coupler",
            "hexie:create_adjustable_semaphore"
    );

    /**
     * Exact 9 CRH2PanelBlock subclasses in {@code H:\hexie} ({@code CRH2PanelBlock},
     * {@code CRH1PanelBlock}, {@code CRH1PlainPanelBlock}, {@code Carriage25GPanelBlock}).
     * All 9 require {@code hinge} and own live {@code hexie:crh2a_part} marking block entities.
     */
    private static final Set<String> CRH2_PANEL_PATHS = Set.of(
            "carriage25g_panel_bottom",
            "carriage25g_panel_upper",
            "crh1a_panel_nowindow",
            "crh1a_panel_small_window",
            "crh1a_panel_wide_window",
            "crh2a_panel_nowindow",
            "crh2a_panel_nowindow_thick",
            "crh2a_panel_small_window",
            "crh2a_panel_wide_window"
    );

    /**
     * Exact 9 non-panel CRH2PartBlock blocks in {@code H:\hexie} ({@code CRH2PartBlock},
     * {@code CRH1FloorBlock}, {@code VariantPartBlock}). None of these own a block entity, so
     * legacy {@code hexie:crh2a_part} render-entity payloads attached to them must be stripped.
     */
    private static final Set<String> CRH2_NON_PANEL_PART_PATHS = Set.of(
            "crh1a_carport_mid",
            "crh1a_carport_side",
            "crh1a_floor",
            "crh1a_skirt",
            "crh2a_carport_mid_antenna",
            "crh2a_carport_side",
            "crh2a_floor",
            "crh2a_skirt_forbogey",
            "crh2a_skirt_normal"
    );

    /**
     * Exact 197 {@code hexie:*} blocks inheriting {@code LegacyPartLayout.OCCUPIED}
     * ({@code HorizontalBlockBase} and {@code VehicleWindowBlock} hierarchies from
     * {@code H:\hexie} {@code BlockInit} [193] and {@code Carriage25Blocks} [4]).
     */
    private static final Set<String> OCCUPIED_PROPERTY_PATHS = Set.of(
            "air_condition_bsp25t",
            "boiling_water_place",
            "carport_25bgzk",
            "carport_25bgzk_air_condition_all",
            "carport_25bgzk_air_condition_side",
            "carport_25bgzkt_centre",
            "carport_25bgzkt_water_tank",
            "carport_25t",
            "carport_25t_toilet",
            "carport_25z",
            "carport_25z_ac",
            "carport_25z_ac_side",
            "carport_bsp25t_centre",
            "carport_centre_25z",
            "carport_cr200j_marshalled",
            "carport_cr200j_marshalled_center",
            "carriage25g_carport_mid",
            "carriage25g_carport_side",
            "carriage25g_panel_bottom",
            "carriage25g_panel_upper",
            "ceilin_shelf",
            "crh1a_carport_mid",
            "crh1a_carport_side",
            "crh1a_floor",
            "crh1a_panel_nowindow",
            "crh1a_panel_small_window",
            "crh1a_panel_wide_window",
            "crh1a_skirt",
            "crh2a_carport_mid_antenna",
            "crh2a_carport_side",
            "crh2a_floor",
            "crh2a_panel_nowindow",
            "crh2a_panel_nowindow_thick",
            "crh2a_panel_small_window",
            "crh2a_panel_wide_window",
            "crh2a_skirt_forbogey",
            "crh2a_skirt_normal",
            "df11g_carport_1",
            "df11g_carport_2",
            "df11g_carport_general",
            "df11g_carport_hexie",
            "df11g_carport_louver",
            "df11g_carport_louver_2",
            "df11g_carport_louver_3",
            "df11g_cowcatcher",
            "df11g_end_face",
            "df11g_panel_cr",
            "df11g_panel_general",
            "df11g_panel_hexie",
            "df11g_panel_mid_front",
            "df11g_panel_mid_front_2",
            "df11g_panel_mid_general",
            "df11g_panel_mid_shades",
            "df11g_panel_mid_window",
            "df11g_panel_shades",
            "direct_drainage_toilet_marshalled_cr200j",
            "direct_drainage_toilet_original_25b",
            "direct_drainage_toilet_original_25g",
            "direct_drainage_toilet_original_25k",
            "direct_drainage_toilet_original_25t",
            "direct_drainage_toilet_original_25z",
            "electric_fence_wall_block",
            "end_face_25b_original_upper",
            "end_face_25b_original_upper_2",
            "end_face_25g_original_upper",
            "end_face_25g_original_upper_2",
            "end_face_25k_original_rubber_upper",
            "end_face_25k_original_rubber_upper_2",
            "end_face_25k_original_upper",
            "end_face_25k_original_upper_2",
            "end_face_25t_original_rubber_upper",
            "end_face_25t_original_rubber_upper_2",
            "end_face_25t_original_upper",
            "end_face_25t_original_upper_2",
            "end_face_25z_original_upper",
            "end_face_25z_original_upper_ac",
            "green_fence",
            "green_fence_45",
            "hxd3d_carport_general",
            "hxd3d_panel_hexie",
            "hxd3d_panel_red",
            "marshalled_window_cr200j_sealed",
            "marshalled_window_cr200j_toilet",
            "marshalled_window_cr200j_wide",
            "marshalled_window_cr200j_wide_sealed",
            "original_color_window_25",
            "original_color_window_25_sealed",
            "original_color_window_25b",
            "original_color_window_25b_small",
            "original_color_window_25b_toilet",
            "original_color_window_25b_wide",
            "original_color_window_25b_wide_sealed",
            "original_color_window_25g_sealed_small",
            "original_color_window_25g_small",
            "original_color_window_25g_small_2",
            "original_color_window_25g_toilet",
            "original_color_window_25g_wide",
            "original_color_window_25g_wide_sealed",
            "original_color_window_25k_sealed_small",
            "original_color_window_25k_small",
            "original_color_window_25k_toilet",
            "original_color_window_25k_wide",
            "original_color_window_25k_wide_sealed",
            "original_color_window_25t_blue",
            "original_color_window_25t_sealed_blue",
            "original_color_window_25t_sealed_small",
            "original_color_window_25t_sealed_small_blue",
            "original_color_window_25t_small",
            "original_color_window_25t_small_blue",
            "original_color_window_25t_toilet",
            "original_color_window_25t_toilet_blue",
            "original_color_window_25t_wide",
            "original_color_window_25t_wide_blue",
            "original_color_window_25t_wide_sealed",
            "original_color_window_25t_wide_sealed_blue",
            "original_color_window_25z",
            "original_color_window_25z_level",
            "original_color_window_25z_small2",
            "original_color_window_25z_toilet",
            "original_color_window_25z_wide",
            "original_color_window_bsp25t_sealed_small_blue",
            "original_color_window_bsp25t_small_blue",
            "original_color_window_bsp25t_toilet_blue",
            "original_color_window_bsp25t_wide_blue",
            "original_color_window_bsp25t_wide_sealed_blue",
            "panel_25_marshalled_bottom",
            "panel_25_marshalled_bottom_line",
            "panel_25_marshalled_mid",
            "panel_25_marshalled_top",
            "panel_25_marshalled_top_b",
            "panel_25_marshalled_window",
            "panel_25b_marshalled_symbol",
            "panel_25b_marshalled_window",
            "panel_25b_original_bottom",
            "panel_25b_original_mid",
            "panel_25b_original_top",
            "panel_25b_original_top_b",
            "panel_25b_original_window",
            "panel_25g_marshalled_symbol",
            "panel_25g_original_bottom",
            "panel_25g_original_mid",
            "panel_25g_original_top",
            "panel_25g_original_window",
            "panel_25k_marshalled_symbol",
            "panel_25k_original_bottom",
            "panel_25k_original_bottom_line",
            "panel_25k_original_mid",
            "panel_25k_original_symbol",
            "panel_25k_original_top",
            "panel_25k_original_window",
            "panel_25t_marshalled_skirt",
            "panel_25t_marshalled_skirt_side",
            "panel_25t_original_bottom",
            "panel_25t_original_bottom_b",
            "panel_25t_original_mid",
            "panel_25t_original_mid_b",
            "panel_25t_original_skirt",
            "panel_25t_original_skirt_side",
            "panel_25t_original_top",
            "panel_25t_original_top_b",
            "panel_25t_original_window",
            "panel_25z_original_bottom_line",
            "panel_25z_original_bottom_side",
            "panel_25z_original_bottom_symbol",
            "panel_25z_original_mid",
            "panel_25z_original_mid_side",
            "panel_25z_original_top",
            "panel_cr200j_marshalled_bottom",
            "panel_cr200j_marshalled_middle",
            "panel_cr200j_marshalled_middle_logo_cr",
            "panel_cr200j_marshalled_top",
            "panel_cr200j_marshalled_top_2",
            "panel_cr200j_marshalled_top_3",
            "panel_marshalled_cr200j_skirt",
            "panel_marshalled_cr200j_skirt_side",
            "panel_xl25t_original_top",
            "slab_25_marshalled_top",
            "slab_25b_original_top",
            "slab_25g_original_top",
            "slab_25k_original_top",
            "slab_25t_original_top",
            "slab_25z_original_top",
            "slab_cr200j_marshalled_top",
            "smooth_quartz_angle_22_up",
            "smooth_quartz_panel_2",
            "smooth_quartz_panel_4",
            "smooth_quartz_panel_half",
            "ss7d_carport_mid",
            "ss7d_carport_side",
            "ss7d_panel_bottom",
            "ss7d_panel_top",
            "ventiduct_25b",
            "widepanel_bsp25t_original_mid",
            "widepanel_marshalled_cr200j",
            "widepanel_marshalled_cr200j_fu_xing",
            "widepanel_marshalled_cr200j_logo_cr",
            "yz_table"
    );

    /**
     * Pure-Java capability view of the active block registry so {@code :core} archive codecs run
     * headlessly while platform adapters ({@code LegacySnapshotMigrationHook}) can plug in the
     * live Minecraft block registry for full coverage of third-party/add-on blocks.
     */
    public interface BlockCapabilities {
        /**
         * Headless default capabilities: recognizes all non-retired blocks and uses the exact
         * built-in HeXie panel/part/head/occupied catalogs.
         */
        BlockCapabilities DEFAULT = id -> id != null && !isLegacyOrRetiredBlockId(id);

        /** Returns {@code true} if {@code id} exists in the target block registry. */
        boolean isKnownBlock(BlockId id);

        /** Returns {@code true} if {@code id} is a CRH2-family modular panel requiring {@code hinge}. */
        default boolean isCrh2Panel(BlockId id) {
            return isBuiltInCrh2Panel(id);
        }

        /** Returns {@code true} if {@code id} declares the legacy {@code occupied} boolean property. */
        default boolean hasOccupiedProperty(BlockId id) {
            return isBuiltInOccupiedPropertyBlock(id);
        }

        /** Returns {@code true} if {@code id} is a CRH2-family modular part block. */
        default boolean isCrh2Part(BlockId id) {
            return isBuiltInCrh2Part(id);
        }

        /** Returns {@code true} if {@code id} is a CRH2 head block. */
        default boolean isCrh2Head(BlockId id) {
            return isBuiltInCrh2Head(id);
        }

        /**
         * Returns {@code true} if {@code id} currently owns a live block entity (its legacy
         * {@code hexie:crh2a_part} / {@code hexie:crh2a_head} entity payload must be preserved).
         */
        default boolean hasBlockEntity(BlockId id) {
            return isBuiltInEntityBlock(id);
        }

        /** Builds a {@link BlockCapabilities} using {@code knownBlock} alongside built-in HeXie catalogs. */
        static BlockCapabilities ofKnownBlocks(Predicate<BlockId> knownBlock) {
            Objects.requireNonNull(knownBlock, "knownBlock");
            return id -> id != null && (id.isAir() || knownBlock.test(id));
        }
    }

    /** Result of migrating a single {@link BlockStateData}. */
    public record MigrationReport(BlockStateData migrated, boolean changed, String reason) {
        public MigrationReport {
            Objects.requireNonNull(migrated, "migrated");
            reason = reason == null ? "" : reason;
        }

        public static MigrationReport unchanged(BlockStateData state) {
            return new MigrationReport(Objects.requireNonNull(state, "state"), false, "");
        }
    }

    /** Result of migrating a carriage cell map ({@code Map<Cell, BlockStateData>}). */
    public record BatchMigrationReport(
            Map<Cell, BlockStateData> migratedBlocks,
            boolean changed,
            int changedCount,
            Set<Cell> removedCells,
            Map<Cell, String> reasons
    ) {
        public BatchMigrationReport {
            Objects.requireNonNull(migratedBlocks, "migratedBlocks");
            Objects.requireNonNull(removedCells, "removedCells");
            Objects.requireNonNull(reasons, "reasons");
            migratedBlocks = Collections.unmodifiableMap(new LinkedHashMap<>(migratedBlocks));
            removedCells = Set.copyOf(removedCells);
            reasons = Collections.unmodifiableMap(new LinkedHashMap<>(reasons));
            if (changedCount < 0) {
                throw new IllegalArgumentException("changedCount must be >= 0");
            }
        }
    }

    /** Result of migrating an indexed {@code .crh} block-state palette. */
    public record PaletteMigrationReport(
            List<BlockStateData> migratedPalette,
            boolean changed,
            int changedCount,
            Map<Integer, String> reasonsByIndex
    ) {
        public PaletteMigrationReport {
            Objects.requireNonNull(migratedPalette, "migratedPalette");
            Objects.requireNonNull(reasonsByIndex, "reasonsByIndex");
            migratedPalette = List.copyOf(migratedPalette);
            reasonsByIndex = Collections.unmodifiableMap(new LinkedHashMap<>(reasonsByIndex));
            if (changedCount < 0) {
                throw new IllegalArgumentException("changedCount must be >= 0");
            }
        }
    }

    private MissingBlockMigration() {}

    // -------------------------------------------------------------------------
    // Core single-state migration
    // -------------------------------------------------------------------------

    /** Migrates {@code state} using headless {@link BlockCapabilities#DEFAULT}. */
    public static MigrationReport migrate(BlockStateData state) {
        return migrate(state, BlockCapabilities.DEFAULT);
    }

    /** Migrates {@code state} checking unknown block IDs against {@code knownBlock}. */
    public static MigrationReport migrate(BlockStateData state, Predicate<BlockId> knownBlock) {
        return migrate(state, BlockCapabilities.ofKnownBlocks(knownBlock));
    }

    /**
     * Migrates a single {@link BlockStateData} according to all {@code H:\hexie}
     * {@code MissingBlockMigration} rules and V3 retired/renamed block mappings.
     *
     * <p>When no change is needed, returns {@link MigrationReport#unchanged(BlockStateData)}
     * holding the exact original {@code state} reference.
     */
    public static MigrationReport migrate(BlockStateData state, BlockCapabilities capabilities) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(capabilities, "capabilities");

        BlockId originalId = state.blockId();
        if (originalId.isAir()) {
            if (state.payload().isPresent()) {
                return new MigrationReport(
                        BlockStateData.AIR,
                        true,
                        "stripped block entity payload from air");
            }
            return MigrationReport.unchanged(state);
        }

        if (isRetiredToAir(originalId)) {
            return new MigrationReport(
                    BlockStateData.AIR,
                    true,
                    "removed retired block " + originalId + " -> " + BlockId.AIR);
        }

        BlockId effectiveId = originalId;
        List<String> reasons = null;

        Optional<BlockId> remapped = remapLegacyBlockId(originalId);
        if (remapped.isPresent()) {
            BlockId target = remapped.get();
            if (!capabilities.isKnownBlock(target)) {
                return new MigrationReport(
                        BlockStateData.AIR,
                        true,
                        "replaced retired block " + originalId + " (target " + target
                                + " unavailable) -> " + BlockId.AIR);
            }
            effectiveId = target;
            reasons = appendReason(reasons, "renamed legacy block " + originalId + " -> " + target);
        } else if (!capabilities.isKnownBlock(originalId)) {
            return new MigrationReport(
                    BlockStateData.AIR,
                    true,
                    "replaced unknown block " + originalId + " -> " + BlockId.AIR);
        }

        // 1. Restore missing legacy panel hinge ("crh2a_panel_wide_window" -> "right", others -> "left").
        Map<String, String> props = state.properties();
        Map<String, String> nextProps = null;

        Optional<String> defaultHinge = defaultLegacyPanelHinge(effectiveId, capabilities);
        if (defaultHinge.isPresent() && !props.containsKey(PROPERTY_HINGE)) {
            nextProps = ensureMutableProps(nextProps, props);
            nextProps.put(PROPERTY_HINGE, defaultHinge.get());
            reasons = appendReason(
                    reasons,
                    "restored missing " + PROPERTY_HINGE + "=" + defaultHinge.get() + " on " + effectiveId);
        }

        // 2. Restore missing legacy part layout "occupied"="false" (old snapshots remain single-root).
        if (capabilities.hasOccupiedProperty(effectiveId) && !props.containsKey(PROPERTY_OCCUPIED)) {
            nextProps = ensureMutableProps(nextProps, props);
            nextProps.put(PROPERTY_OCCUPIED, OCCUPIED_FALSE);
            reasons = appendReason(
                    reasons,
                    "restored missing " + PROPERTY_OCCUPIED + "=" + OCCUPIED_FALSE + " on " + effectiveId);
        }

        // 3. Strip retired render/Simurail block-entity payloads without discarding live or unrelated BEs.
        Optional<CellPayload> nextPayload = state.payload();
        if (nextPayload.isPresent()) {
            CellPayload rawPayload = nextPayload.get();
            if (rawPayload instanceof OpaqueNbtFallback opaque) {
                if (isRetiredBlockEntityId(effectiveId, opaque.blockEntityTypeId(), capabilities)) {
                    nextPayload = Optional.empty();
                    reasons = appendReason(
                            reasons,
                            "stripped retired block entity '" + opaque.blockEntityTypeId()
                                    + "' from " + effectiveId);
                }
            } else if (rawPayload instanceof SignageCellData.VehicleMarkingPanel) {
                if (capabilities.isCrh2Part(effectiveId) && !capabilities.hasBlockEntity(effectiveId)) {
                    nextPayload = Optional.empty();
                    reasons = appendReason(
                            reasons,
                            "stripped retired " + RETIRED_CRH2A_PART_BE_ID + " payload from " + effectiveId);
                }
            } else if (rawPayload instanceof HeadCellData.Crh2Head crh2) {
                if ((capabilities.isCrh2Head(effectiveId) && !capabilities.hasBlockEntity(effectiveId))
                        || CRH2A_HEAD_FLOOR.equals(effectiveId)) {
                    nextPayload = Optional.empty();
                    reasons = appendReason(
                            reasons,
                            "stripped retired " + RETIRED_CRH2A_HEAD_BE_ID + " payload from " + effectiveId);
                } else if (crh2.hasPhysicalBogeyOpaque()) {
                    nextPayload = Optional.of(
                            new HeadCellData.Crh2Head(crh2.number(), crh2.bogeyEnabled(), crh2.bogey()));
                    reasons = appendReason(
                            reasons,
                            "stripped retired physical head bogey payload from " + effectiveId);
                }
            }
        }

        if (reasons == null) {
            return MigrationReport.unchanged(state);
        }

        BlockStateData migrated = new BlockStateData(
                effectiveId,
                nextProps != null ? nextProps : props,
                nextPayload);
        return new MigrationReport(migrated, true, String.join("; ", reasons));
    }

    /**
     * Crash-safe entry point for raw block-ID strings read from legacy {@code .crh} archives or
     * world saves: malformed or unparseable IDs migrate cleanly to {@link BlockStateData#AIR}.
     */
    public static MigrationReport migrateRaw(
            String rawBlockId,
            Map<String, String> properties,
            Optional<CellPayload> payload) {
        return migrateRaw(rawBlockId, properties, payload, BlockCapabilities.DEFAULT);
    }

    /**
     * Crash-safe entry point for raw block-ID strings with custom {@link BlockCapabilities}.
     */
    public static MigrationReport migrateRaw(
            String rawBlockId,
            Map<String, String> properties,
            Optional<CellPayload> payload,
            BlockCapabilities capabilities) {
        Objects.requireNonNull(capabilities, "capabilities");
        if (rawBlockId == null || rawBlockId.isBlank()) {
            return new MigrationReport(
                    BlockStateData.AIR,
                    true,
                    "replaced blank block id -> " + BlockId.AIR);
        }
        BlockId parsed;
        try {
            parsed = BlockId.parse(rawBlockId.trim());
        } catch (IllegalArgumentException invalid) {
            return new MigrationReport(
                    BlockStateData.AIR,
                    true,
                    "replaced invalid block id '" + rawBlockId + "' -> " + BlockId.AIR);
        }
        Map<String, String> safeProps = properties == null ? Map.of() : properties;
        Optional<CellPayload> safePayload = payload == null ? Optional.empty() : payload;
        return migrate(new BlockStateData(parsed, safeProps, safePayload), capabilities);
    }

    // -------------------------------------------------------------------------
    // Batch / palette / actor pruning helpers
    // -------------------------------------------------------------------------

    /**
     * Migrates all cells in {@code blocks} using {@link BlockCapabilities#DEFAULT}, preserving
     * replaced cells as {@link BlockStateData#AIR} so local positions and support indices remain
     * aligned (matching {@code H:\hexie} snapshot {@code Blocks} semantics).
     */
    public static BatchMigrationReport migrateBlocks(Map<Cell, BlockStateData> blocks) {
        return migrateBlocks(blocks, BlockCapabilities.DEFAULT, true);
    }

    /**
     * Migrates all cells in {@code blocks}.
     *
     * @param preserveReplacedAsAir when {@code true}, retired/unknown blocks remain mapped to
     *                              {@link BlockStateData#AIR} at their original cell (snapshot
     *                              {@code Blocks} semantics); when {@code false}, newly-aired
     *                              cells are omitted from {@code migratedBlocks} and reported in
     *                              {@code removedCells} (working-state {@code ChangedBlocks} /
     *                              sparse {@code .crh} semantics).
     */
    public static BatchMigrationReport migrateBlocks(
            Map<Cell, BlockStateData> blocks,
            BlockCapabilities capabilities,
            boolean preserveReplacedAsAir) {
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(capabilities, "capabilities");

        Map<Cell, BlockStateData> out = new LinkedHashMap<>(blocks.size());
        Set<Cell> removed = new LinkedHashSet<>();
        Map<Cell, String> reasons = new LinkedHashMap<>();
        int changedCount = 0;

        for (Map.Entry<Cell, BlockStateData> entry : blocks.entrySet()) {
            Cell cell = Objects.requireNonNull(entry.getKey(), "cell");
            BlockStateData original = Objects.requireNonNull(entry.getValue(), "state");
            MigrationReport report = migrate(original, capabilities);
            if (report.changed()) {
                changedCount++;
                reasons.put(cell, report.reason());
                boolean becameAir = !original.isAir() && report.migrated().isAir();
                if (becameAir) {
                    removed.add(cell);
                    if (preserveReplacedAsAir) {
                        out.put(cell, BlockStateData.AIR);
                    }
                } else {
                    out.put(cell, report.migrated());
                }
            } else {
                out.put(cell, original);
            }
        }

        return new BatchMigrationReport(out, changedCount > 0, changedCount, removed, reasons);
    }

    /** Migrates every entry in a {@code .crh} block-state palette while preserving indices. */
    public static PaletteMigrationReport migratePalette(List<BlockStateData> palette) {
        return migratePalette(palette, BlockCapabilities.DEFAULT);
    }

    /**
     * Migrates every entry in a {@code .crh} block-state palette using {@code capabilities},
     * preserving exact palette indices so indexed block cells remain aligned.
     */
    public static PaletteMigrationReport migratePalette(
            List<BlockStateData> palette,
            BlockCapabilities capabilities) {
        Objects.requireNonNull(palette, "palette");
        Objects.requireNonNull(capabilities, "capabilities");

        List<BlockStateData> out = new ArrayList<>(palette.size());
        Map<Integer, String> reasons = new LinkedHashMap<>();
        int changedCount = 0;

        for (int i = 0; i < palette.size(); i++) {
            BlockStateData original = Objects.requireNonNull(palette.get(i), "palette[" + i + "]");
            MigrationReport report = migrate(original, capabilities);
            out.add(report.migrated());
            if (report.changed()) {
                changedCount++;
                reasons.put(i, report.reason());
            }
        }

        return new PaletteMigrationReport(out, changedCount > 0, changedCount, reasons);
    }

    /**
     * Pure-Java equivalent of pruning {@code Actors} and {@code ChangedBlocks} entries whose
     * recorded {@code Pos} belongs to {@code missingPositions}.
     *
     * <p>Returns the exact original {@code entries} reference when nothing is pruned.
     */
    public static <T> List<T> pruneEntriesAtPositions(
            List<T> entries,
            Function<T, Cell> positionExtractor,
            Set<Cell> missingPositions) {
        Objects.requireNonNull(entries, "entries");
        Objects.requireNonNull(positionExtractor, "positionExtractor");
        Objects.requireNonNull(missingPositions, "missingPositions");
        if (entries.isEmpty() || missingPositions.isEmpty()) {
            return entries;
        }
        List<T> filtered = null;
        for (int i = 0; i < entries.size(); i++) {
            T item = entries.get(i);
            Cell pos = positionExtractor.apply(item);
            if (pos != null && missingPositions.contains(pos)) {
                if (filtered == null) {
                    filtered = new ArrayList<>(entries.size() - 1);
                    for (int j = 0; j < i; j++) {
                        filtered.add(entries.get(j));
                    }
                }
            } else if (filtered != null) {
                filtered.add(item);
            }
        }
        return filtered == null ? entries : Collections.unmodifiableList(filtered);
    }

    // -------------------------------------------------------------------------
    // Granular rule queries (reused by Z6-C03, Z6-C04, and Wave 4 GAP-C03b)
    // -------------------------------------------------------------------------

    /**
     * Returns the canonical active replacement for a renamed legacy block ID, or empty if the ID
     * is not a renamed legacy block.
     */
    public static Optional<BlockId> remapLegacyBlockId(BlockId id) {
        if (id == null) {
            return Optional.empty();
        }
        if (simurailCompatEnabled && id.isHexie() && "crh2a_physical_head".equals(id.path())) {
            return Optional.empty();
        }
        return Optional.ofNullable(LEGACY_BLOCK_RENAMES.get(id));
    }

    /**
     * Returns {@code true} for permanently retired legacy/Simurail/Create block IDs that must be
     * removed and replaced with {@link BlockStateData#AIR}.
     */
    public static boolean isRetiredToAir(BlockId id) {
        if (id == null || !id.isHexie()) {
            return false;
        }
        String path = id.path();
        if (simurailCompatEnabled && ("crh2a_physical_head".equals(path) || "crh2a_physical_head_bogey".equals(path))) {
            return false;
        }
        if (RETIRED_TO_AIR_HEXIE_PATHS.contains(path)) {
            return true;
        }
        if (path.startsWith("crh2a_physical_head") && !LEGACY_BLOCK_RENAMES.containsKey(id)) {
            return true;
        }
        return path.startsWith("railx_create_");
    }

    /** Returns {@code true} if {@code id} is either renamed or retired to air. */
    public static boolean isLegacyOrRetiredBlockId(BlockId id) {
        return isRetiredToAir(id) || remapLegacyBlockId(id).isPresent();
    }

    /**
     * Returns the legacy default {@code hinge} value ({@code "right"} for
     * {@code crh2a_panel_wide_window}, {@code "left"} for all other CRH2 panels) using built-in
     * capabilities, or empty if {@code id} is not a CRH2 panel.
     */
    public static Optional<String> defaultLegacyPanelHinge(BlockId id) {
        return defaultLegacyPanelHinge(id, BlockCapabilities.DEFAULT);
    }

    /**
     * Returns the legacy default {@code hinge} value for {@code id} using {@code capabilities}.
     *
     * <p>Before {@code hinge} was introduced, {@code crh2a_panel_wide_window} extended along
     * local {@code +X}; its original geometry is now the {@code "right"} variant, preserving
     * existing proxy positions. All other CRH2-family panels default to {@code "left"}.
     */
    public static Optional<String> defaultLegacyPanelHinge(BlockId id, BlockCapabilities capabilities) {
        Objects.requireNonNull(capabilities, "capabilities");
        if (id == null || !capabilities.isCrh2Panel(id)) {
            return Optional.empty();
        }
        return Optional.of(CRH2A_PANEL_WIDE_WINDOW.path().equals(id.path()) ? HINGE_RIGHT : HINGE_LEFT);
    }

    /**
     * Returns {@code true} if a block-entity type ID is retired for {@code blockId} under
     * {@link BlockCapabilities#DEFAULT}.
     */
    public static boolean isRetiredBlockEntityId(BlockId blockId, String blockEntityTypeId) {
        return isRetiredBlockEntityId(blockId, blockEntityTypeId, BlockCapabilities.DEFAULT);
    }

    /**
     * Returns {@code true} if {@code blockEntityTypeId} is a retired block entity for
     * {@code blockId} and should be stripped:
     * <ul>
     *   <li>Always strips permanently retired BE IDs ({@code hexie:crh2a_physical_head_bogey},
     *       {@code hexie:test_driving_console}, {@code hexie:test_coupler},
     *       {@code hexie:create_adjustable_semaphore}, and {@code simurail:*}).</li>
     *   <li>Matches exact {@code H:\hexie} {@code MissingBlockMigration.removeRetiredRenderEntity}:
     *       strips {@code hexie:crh2a_part} on non-entity {@code CRH2PartBlock}s and
     *       {@code hexie:crh2a_head} on non-entity {@code CRH2HeadBlock}s while preserving live
     *       entities and unrelated third-party/vanilla BE payloads (e.g. {@code minecraft:chest}).</li>
     * </ul>
     */
    public static boolean isRetiredBlockEntityId(
            BlockId blockId,
            String blockEntityTypeId,
            BlockCapabilities capabilities) {
        Objects.requireNonNull(capabilities, "capabilities");
        if (blockId == null || blockEntityTypeId == null || blockEntityTypeId.isBlank()) {
            return false;
        }
        String entityId = blockEntityTypeId.trim().toLowerCase(Locale.ROOT);
        if (simurailCompatEnabled && ("hexie:crh2a_physical_head_bogey".equals(entityId) || entityId.startsWith("simurail:"))) {
            return false;
        }
        if (ALWAYS_RETIRED_BE_IDS.contains(entityId) || entityId.startsWith("simurail:")) {
            return true;
        }
        boolean retiredRenderEntity =
                (capabilities.isCrh2Part(blockId) && RETIRED_CRH2A_PART_BE_ID.equals(entityId))
                || ((capabilities.isCrh2Head(blockId) || CRH2A_HEAD_FLOOR.equals(blockId))
                        && RETIRED_CRH2A_HEAD_BE_ID.equals(entityId));
        return retiredRenderEntity && !capabilities.hasBlockEntity(blockId);
    }

    public static boolean isBuiltInCrh2Panel(BlockId id) {
        return id != null && id.isHexie() && CRH2_PANEL_PATHS.contains(id.path());
    }

    public static boolean isBuiltInCrh2Part(BlockId id) {
        return id != null && id.isHexie()
                && (CRH2_PANEL_PATHS.contains(id.path()) || CRH2_NON_PANEL_PART_PATHS.contains(id.path()));
    }

    public static boolean isBuiltInCrh2Head(BlockId id) {
        return CRH2A_HEAD.equals(id);
    }

    public static boolean isBuiltInOccupiedPropertyBlock(BlockId id) {
        return id != null && id.isHexie() && OCCUPIED_PROPERTY_PATHS.contains(id.path());
    }

    public static boolean isBuiltInEntityBlock(BlockId id) {
        return isBuiltInCrh2Panel(id) || isBuiltInCrh2Head(id);
    }

    // -------------------------------------------------------------------------
    // Backup path helpers ("hexie-backups/missing-blocks/")
    // -------------------------------------------------------------------------

    /** Returns {@code <worldRoot>/hexie-backups/missing-blocks}. */
    public static Path backupDirectory(Path worldRoot) {
        Objects.requireNonNull(worldRoot, "worldRoot");
        return worldRoot.resolve(BACKUP_ROOT_DIR).resolve(BACKUP_SUB_DIR);
    }

    /** Returns {@code <worldRoot>/hexie-backups/missing-blocks/<safeName>-<uuid>.nbt}. */
    public static Path backupFilePath(Path worldRoot, String snapshotName) {
        return backupFilePath(worldRoot, snapshotName, UUID.randomUUID(), DEFAULT_BACKUP_EXTENSION);
    }

    /** Returns {@code <worldRoot>/hexie-backups/missing-blocks/<safeName>-<backupId><ext>}. */
    public static Path backupFilePath(Path worldRoot, String snapshotName, UUID backupId, String extension) {
        return backupDirectory(worldRoot).resolve(backupFileName(snapshotName, backupId, extension));
    }

    /** Returns {@code "hexie-backups/missing-blocks/<safeName>-<uuid>.nbt"}. */
    public static String backupRelativePath(String snapshotName) {
        return backupRelativePath(snapshotName, UUID.randomUUID(), DEFAULT_BACKUP_EXTENSION);
    }

    /** Returns {@code "hexie-backups/missing-blocks/<safeName>-<backupId><ext>"}. */
    public static String backupRelativePath(String snapshotName, UUID backupId, String extension) {
        return BACKUP_RELATIVE_DIR + backupFileName(snapshotName, backupId, extension);
    }

    /** Formats a path-traversal-safe backup filename {@code <safeName>-<backupId><ext>}. */
    public static String backupFileName(String snapshotName, UUID backupId, String extension) {
        Objects.requireNonNull(backupId, "backupId");
        String safeName = sanitizeBackupName(snapshotName);
        String safeExt = sanitizeExtension(extension);
        return safeName + "-" + backupId + safeExt;
    }

    private static String sanitizeBackupName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "carriage";
        }
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), MAX_BACKUP_NAME_LENGTH));
        for (int i = 0; i < raw.length() && sb.length() < MAX_BACKUP_NAME_LENGTH; i++) {
            char c = raw.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '-' || c == '_';
            sb.append(ok ? c : '_');
        }
        int start = 0;
        int end = sb.length();
        while (start < end && sb.charAt(start) == '_') {
            start++;
        }
        while (end > start && sb.charAt(end - 1) == '_') {
            end--;
        }
        return start < end ? sb.substring(start, end) : "carriage";
    }

    private static String sanitizeExtension(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_BACKUP_EXTENSION;
        }
        String trimmed = raw.trim();
        int idx = 0;
        while (idx < trimmed.length() && trimmed.charAt(idx) == '.') {
            idx++;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = idx; i < trimmed.length() && sb.length() < 16; i++) {
            char c = trimmed.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9');
            if (ok) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.length() == 0 ? DEFAULT_BACKUP_EXTENSION : "." + sb;
    }

    private static Map<String, String> ensureMutableProps(
            Map<String, String> mutable,
            Map<String, String> original) {
        return mutable != null ? mutable : new LinkedHashMap<>(original);
    }

    private static List<String> appendReason(List<String> reasons, String detail) {
        List<String> list = reasons != null ? reasons : new ArrayList<>(2);
        list.add(detail);
        return list;
    }
}
