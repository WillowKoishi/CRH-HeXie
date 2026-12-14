package willow.train.hexie.signage;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.signage.SignagePanelEnums.PanelTypes;
import willow.train.hexie.signage.SignagePanelEnums.SlabTypes;
import willow.train.hexie.signage.SignagePanelEnums.UpperPanelTypes;

/**
 * Pure-Java bidirectional catalog and conversion/reversion planner for all 46 legacy 25-series
 * carriage panels ({@code 21} bottom/mid panels, {@code 12} upper panels, {@code 13} top slabs &amp;
 * direct-drainage toilet slabs) migrated verbatim from {@code H:\hexie} {@code PanelTypesUtil},
 * {@code PanelConversion}, and {@code PanelAttachmentRemoval.plainPanel}.
 */
public final class PanelConversionCatalog {

    // Exact converted legacy sign block IDs (verbatim from BlockInit.java:414-432)
    public static final BlockId TRAIN_BOTTOM_PANEL_BLOCK = BlockId.hexie("train_bottom_panel_block");
    public static final BlockId LAQUERED_BOARD_BLOCK     = BlockId.hexie("laquered_board_block");
    public static final BlockId TRAIN_NO_BLOCK           = BlockId.hexie("train_no_block");
    public static final BlockId TRAIN_SPEED_BLOCK        = BlockId.hexie("train_speed_block");

    // Exact display block/item IDs (verbatim from BlockInit.java:247-248)
    public static final BlockId CRH2A_ELECTRONIC_SIGNAGE      = BlockId.hexie("crh2a_electronic_signage");
    public static final BlockId CRH2A_CARRIAGE_NUMBER_DISPLAY = BlockId.hexie("crh2a_carriage_number_display");

    // Exact editable-panel tool/item IDs (verbatim from EditablePanelItemInit.java & LogoItemInit.java)
    public static final BlockId ITEM_BRUSH          = BlockId.hexie("brush");
    public static final BlockId ITEM_COLORED_BRUSH  = BlockId.hexie("colored_brush");
    public static final BlockId ITEM_LACQUERED_BOARD = BlockId.hexie("laquered_board_item");
    public static final BlockId ITEM_STICKER        = BlockId.hexie("sticker_item");
    public static final BlockId ITEM_PANEL_TEXT     = BlockId.hexie("panel_text");
    public static final BlockId ITEM_CRH_LOGO       = BlockId.hexie("crh_logo");
    public static final BlockId ITEM_HARMONY_WRENCH = BlockId.hexie("harmony_wrench");
    public static final BlockId ITEM_FLOOR_SWITCHER_LEGACY = BlockId.hexie("floor_switcher");

    // Exact blockstate property names
    public static final String PROP_TYPE           = "type";
    public static final String PROP_FACING         = "facing";
    public static final String PROP_HINGE          = "hinge";
    public static final String PROP_OPEN           = "open";
    public static final String PROP_DISPLAY_MOUNT  = "display_mount";
    public static final String PROP_DISPLAY_COLUMN = "display_column";

    private static final Set<String> BOTTOM_CONVERTED_KEEP_PROPS = Set.of(PROP_FACING, PROP_HINGE);
    private static final Set<String> UPPER_CONVERTED_KEEP_PROPS  = Set.of(PROP_FACING, PROP_HINGE);
    private static final Set<String> SLAB_CONVERTED_KEEP_PROPS   = Set.of(PROP_FACING);

    // Exact fallback plain blocks (verbatim from PanelTypesUtil.java:120-154)
    public static final BlockId DEFAULT_BOTTOM_BLOCK = BlockId.hexie("panel_25b_original_bottom");
    public static final BlockId DEFAULT_UPPER_BLOCK  = BlockId.hexie("panel_25b_original_top");
    public static final BlockId DEFAULT_SLAB_BLOCK   = BlockId.hexie("slab_25_marshalled_top");

    private static final Map<BlockId, PanelTypes> BOTTOM_BY_BLOCK;
    private static final Map<PanelTypes, BlockId> BOTTOM_BY_TYPE;

    private static final Map<BlockId, UpperPanelTypes> UPPER_BY_BLOCK;
    private static final Map<UpperPanelTypes, BlockId> UPPER_BY_TYPE;

    private static final Map<BlockId, SlabTypes> SLAB_BY_BLOCK;
    private static final Map<SlabTypes, BlockId> SLAB_BY_TYPE;

    static {
        // 21 bottom/mid panels (exact verbatim order from PanelTypesUtil.registerPanel & BlockInit.java)
        Map<BlockId, PanelTypes> b2t = new LinkedHashMap<>(21);
        b2t.put(BlockId.hexie("panel_25b_original_bottom"), PanelTypes.P25B);
        b2t.put(BlockId.hexie("panel_25g_original_bottom"), PanelTypes.P25G);
        b2t.put(BlockId.hexie("panel_25z_original_bottom_side"), PanelTypes.P25ZA);
        b2t.put(BlockId.hexie("panel_25z_original_bottom_line"), PanelTypes.P25ZB);
        b2t.put(BlockId.hexie("panel_25z_original_bottom_symbol"), PanelTypes.P25ZC);
        b2t.put(BlockId.hexie("panel_25k_original_bottom"), PanelTypes.P25KA);
        b2t.put(BlockId.hexie("panel_25k_original_bottom_line"), PanelTypes.P25KB);
        b2t.put(BlockId.hexie("panel_25k_original_symbol"), PanelTypes.P25KC);
        b2t.put(BlockId.hexie("panel_25t_original_bottom"), PanelTypes.P25TA);
        b2t.put(BlockId.hexie("panel_25t_original_bottom_b"), PanelTypes.P25TB);
        b2t.put(BlockId.hexie("panel_25b_marshalled_symbol"), PanelTypes.M25B);
        b2t.put(BlockId.hexie("panel_25g_marshalled_symbol"), PanelTypes.M25G);
        b2t.put(BlockId.hexie("panel_25k_marshalled_symbol"), PanelTypes.M25KA);
        b2t.put(BlockId.hexie("panel_25_marshalled_bottom"), PanelTypes.M25Z);
        b2t.put(BlockId.hexie("panel_25_marshalled_bottom_line"), PanelTypes.M25T);
        b2t.put(BlockId.hexie("panel_cr200j_marshalled_bottom"), PanelTypes.M25KB);
        b2t.put(BlockId.hexie("panel_25b_original_mid"), PanelTypes.P25BM);
        b2t.put(BlockId.hexie("panel_25g_original_mid"), PanelTypes.P25GM);
        b2t.put(BlockId.hexie("panel_25k_original_mid"), PanelTypes.P25KM);
        b2t.put(BlockId.hexie("panel_25t_original_mid"), PanelTypes.P25TM);
        b2t.put(BlockId.hexie("panel_25_marshalled_mid"), PanelTypes.M25M);
        BOTTOM_BY_BLOCK = Collections.unmodifiableMap(b2t);

        Map<PanelTypes, BlockId> t2b = new EnumMap<>(PanelTypes.class);
        for (Map.Entry<BlockId, PanelTypes> e : b2t.entrySet()) {
            t2b.putIfAbsent(e.getValue(), e.getKey());
        }
        BOTTOM_BY_TYPE = Collections.unmodifiableMap(t2b);

        // 12 upper panels (exact verbatim order from PanelTypesUtil.registerUpperPanel & BlockInit.java)
        Map<BlockId, UpperPanelTypes> u2t = new LinkedHashMap<>(12);
        u2t.put(BlockId.hexie("panel_25b_original_top"), UpperPanelTypes.P25BA);
        u2t.put(BlockId.hexie("panel_25b_original_top_b"), UpperPanelTypes.P25BB);
        u2t.put(BlockId.hexie("panel_25g_original_top"), UpperPanelTypes.P25G);
        u2t.put(BlockId.hexie("panel_25z_original_top"), UpperPanelTypes.P25Z);
        u2t.put(BlockId.hexie("panel_25k_original_top"), UpperPanelTypes.P25K);
        u2t.put(BlockId.hexie("panel_25t_original_top"), UpperPanelTypes.P25TA);
        u2t.put(BlockId.hexie("panel_25t_original_top_b"), UpperPanelTypes.P25TB);
        u2t.put(BlockId.hexie("panel_xl25t_original_top"), UpperPanelTypes.P25TC);
        u2t.put(BlockId.hexie("panel_25_marshalled_top"), UpperPanelTypes.M25A);
        u2t.put(BlockId.hexie("panel_25_marshalled_top_b"), UpperPanelTypes.M25B);
        u2t.put(BlockId.hexie("panel_cr200j_marshalled_top"), UpperPanelTypes.CR200J);
        u2t.put(BlockId.hexie("panel_cr200j_marshalled_top_3"), UpperPanelTypes.CR200J_3);
        UPPER_BY_BLOCK = Collections.unmodifiableMap(u2t);

        Map<UpperPanelTypes, BlockId> t2u = new EnumMap<>(UpperPanelTypes.class);
        for (Map.Entry<BlockId, UpperPanelTypes> e : u2t.entrySet()) {
            t2u.putIfAbsent(e.getValue(), e.getKey());
        }
        UPPER_BY_TYPE = Collections.unmodifiableMap(t2u);

        // 13 slabs & direct-drainage toilets (exact verbatim order from PanelTypesUtil.registerSlabPanel & BlockInit.java)
        Map<BlockId, SlabTypes> s2t = new LinkedHashMap<>(13);
        s2t.put(BlockId.hexie("slab_25_marshalled_top"), SlabTypes.S25M);
        s2t.put(BlockId.hexie("slab_25b_original_top"), SlabTypes.S25B);
        s2t.put(BlockId.hexie("slab_25z_original_top"), SlabTypes.S25Z);
        s2t.put(BlockId.hexie("slab_25g_original_top"), SlabTypes.S25G);
        s2t.put(BlockId.hexie("slab_25t_original_top"), SlabTypes.S25T);
        s2t.put(BlockId.hexie("slab_25k_original_top"), SlabTypes.S25K);
        s2t.put(BlockId.hexie("slab_cr200j_marshalled_top"), SlabTypes.CR200J);
        s2t.put(BlockId.hexie("direct_drainage_toilet_original_25b"), SlabTypes.D25B);
        s2t.put(BlockId.hexie("direct_drainage_toilet_original_25g"), SlabTypes.D25G);
        s2t.put(BlockId.hexie("direct_drainage_toilet_original_25k"), SlabTypes.D25K);
        s2t.put(BlockId.hexie("direct_drainage_toilet_original_25t"), SlabTypes.D25T);
        s2t.put(BlockId.hexie("direct_drainage_toilet_original_25z"), SlabTypes.D25Z);
        s2t.put(BlockId.hexie("direct_drainage_toilet_marshalled_cr200j"), SlabTypes.DCR200J);
        SLAB_BY_BLOCK = Collections.unmodifiableMap(s2t);

        Map<SlabTypes, BlockId> t2s = new EnumMap<>(SlabTypes.class);
        for (Map.Entry<BlockId, SlabTypes> e : s2t.entrySet()) {
            t2s.putIfAbsent(e.getValue(), e.getKey());
        }
        SLAB_BY_TYPE = Collections.unmodifiableMap(t2s);
    }

    /** Tool used to convert an unassembled plain 25-series panel into an editable sign block. */
    public enum ConversionTool {
        COLORED_BRUSH,
        LACQUERED_BOARD,
        STICKER;

        public static Optional<ConversionTool> fromItemId(BlockId itemId) {
            if (itemId == null) return Optional.empty();
            if (ITEM_COLORED_BRUSH.equals(itemId)) return Optional.of(COLORED_BRUSH);
            if (ITEM_LACQUERED_BOARD.equals(itemId)) return Optional.of(LACQUERED_BOARD);
            if (ITEM_STICKER.equals(itemId)) return Optional.of(STICKER);
            return Optional.empty();
        }
    }

    /** Status matching original {@code PanelConversion}'s {@code PASS} vs {@code FAIL} vs success distinction. */
    public enum ConversionStatus {
        /** Tool and block form a valid conversion; {@code plan} is present. */
        READY,
        /** Tool or block does not support conversion (MC caller returns {@code PASS}). */
        NOT_APPLICABLE,
        /** Block currently hosts an electronic passenger display that must be removed first (MC caller returns {@code FAIL}). */
        BLOCKED_BY_MOUNTED_DISPLAY,
        /** Conversion was ready, but applying the block-space mutation failed. */
        MUTATION_FAILED
    }

    /** Planned static panel -> legacy sign conversion (pure-Java target state + consumption rule). */
    public record ConversionPlan(
            BlockStateData targetState,
            boolean consumesColoredBrushDurability,
            Optional<BlockId> consumedItem
    ) {
        public ConversionPlan {
            Objects.requireNonNull(targetState, "targetState");
            Objects.requireNonNull(consumedItem, "consumedItem");
        }
    }

    /** Outcome of evaluating {@link #evaluateConversion(BlockStateData, ConversionTool)}. */
    public record ConversionResult(ConversionStatus status, Optional<ConversionPlan> plan) {
        public static final ConversionResult NOT_APPLICABLE =
                new ConversionResult(ConversionStatus.NOT_APPLICABLE, Optional.empty());
        public static final ConversionResult BLOCKED_BY_MOUNTED_DISPLAY =
                new ConversionResult(ConversionStatus.BLOCKED_BY_MOUNTED_DISPLAY, Optional.empty());
        public static final ConversionResult MUTATION_FAILED =
                new ConversionResult(ConversionStatus.MUTATION_FAILED, Optional.empty());

        public ConversionResult {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(plan, "plan");
        }

        public static ConversionResult ready(ConversionPlan plan) {
            return new ConversionResult(ConversionStatus.READY, Optional.of(Objects.requireNonNull(plan, "plan")));
        }

        public boolean isReady() {
            return status == ConversionStatus.READY && plan.isPresent();
        }
    }

    /** Planned legacy sign -> plain panel reversion (used by White Brush {@code PanelAttachmentRemoval}). */
    public record RevertPlan(
            BlockStateData plainState,
            Optional<BlockId> recoveredItem
    ) {
        public RevertPlan {
            Objects.requireNonNull(plainState, "plainState");
            Objects.requireNonNull(recoveredItem, "recoveredItem");
        }
    }

    private PanelConversionCatalog() {}

    // =========================================================================
    // Immutable Catalog Views & Lookups (1:1 to PanelTypesUtil.java)
    // =========================================================================

    public static Map<BlockId, PanelTypes> bottomPanels() { return BOTTOM_BY_BLOCK; }
    public static Map<BlockId, UpperPanelTypes> upperPanels() { return UPPER_BY_BLOCK; }
    public static Map<BlockId, SlabTypes> slabPanels() { return SLAB_BY_BLOCK; }

    public static boolean canTransformBottom(BlockId blockId) {
        return blockId != null && BOTTOM_BY_BLOCK.containsKey(blockId);
    }

    public static boolean canTransformPanel(BlockId blockId) {
        return canTransformBottom(blockId);
    }

    public static boolean canTransformUpper(BlockId blockId) {
        return blockId != null && UPPER_BY_BLOCK.containsKey(blockId);
    }

    public static boolean canTransformUpperPanel(BlockId blockId) {
        return canTransformUpper(blockId);
    }

    public static boolean canTransformSlab(BlockId blockId) {
        return blockId != null && SLAB_BY_BLOCK.containsKey(blockId);
    }

    public static boolean isLegacyConvertedSign(BlockId blockId) {
        return TRAIN_BOTTOM_PANEL_BLOCK.equals(blockId)
                || LAQUERED_BOARD_BLOCK.equals(blockId)
                || TRAIN_NO_BLOCK.equals(blockId)
                || TRAIN_SPEED_BLOCK.equals(blockId);
    }

    public static Optional<PanelTypes> matchBottomBlock(BlockId blockId) {
        return blockId == null ? Optional.empty() : Optional.ofNullable(BOTTOM_BY_BLOCK.get(blockId));
    }

    /** Matches {@code PanelTypesUtil.matchBottomBlock2Panel} defaulting to {@link PanelTypes#P25B}. */
    public static PanelTypes matchBottomBlockOrDefault(BlockId blockId) {
        return blockId == null ? PanelTypes.P25B : BOTTOM_BY_BLOCK.getOrDefault(blockId, PanelTypes.P25B);
    }

    /** Matches {@code PanelTypesUtil.matchBottomPanel2Block} defaulting to {@code hexie:panel_25b_original_bottom}. */
    public static BlockId matchBottomType(PanelTypes type) {
        return type == null ? DEFAULT_BOTTOM_BLOCK : BOTTOM_BY_TYPE.getOrDefault(type, DEFAULT_BOTTOM_BLOCK);
    }

    public static Optional<UpperPanelTypes> matchUpperBlock(BlockId blockId) {
        return blockId == null ? Optional.empty() : Optional.ofNullable(UPPER_BY_BLOCK.get(blockId));
    }

    /** Matches {@code PanelTypesUtil.matchUpperBlock2Panel} defaulting to {@link UpperPanelTypes#P25BA}. */
    public static UpperPanelTypes matchUpperBlockOrDefault(BlockId blockId) {
        return blockId == null ? UpperPanelTypes.P25BA : UPPER_BY_BLOCK.getOrDefault(blockId, UpperPanelTypes.P25BA);
    }

    /** Matches {@code PanelTypesUtil.matchUpperPanel2Block} defaulting to {@code hexie:panel_25b_original_top}. */
    public static BlockId matchUpperType(UpperPanelTypes type) {
        return type == null ? DEFAULT_UPPER_BLOCK : UPPER_BY_TYPE.getOrDefault(type, DEFAULT_UPPER_BLOCK);
    }

    public static Optional<SlabTypes> matchSlabBlock(BlockId blockId) {
        return blockId == null ? Optional.empty() : Optional.ofNullable(SLAB_BY_BLOCK.get(blockId));
    }

    /** Matches {@code PanelTypesUtil.matchSlabBlock2Panel} defaulting to {@link SlabTypes#S25M}. */
    public static SlabTypes matchSlabBlockOrDefault(BlockId blockId) {
        return blockId == null ? SlabTypes.S25M : SLAB_BY_BLOCK.getOrDefault(blockId, SlabTypes.S25M);
    }

    /** Matches {@code PanelTypesUtil.matchSlabPanel2Block} defaulting to {@code hexie:slab_25_marshalled_top}. */
    public static BlockId matchSlabType(SlabTypes type) {
        return type == null ? DEFAULT_SLAB_BLOCK : SLAB_BY_TYPE.getOrDefault(type, DEFAULT_SLAB_BLOCK);
    }

    // =========================================================================
    // Conversion & Reversion Planning (1:1 to PanelConversion & PanelAttachmentRemoval)
    // =========================================================================

    /** Runtime block states use "displays", while conversion data can use "display_mount". */
    public static PanelDisplayLayout displayLayout(BlockStateData state) {
        if (state == null || state.isAir()) return PanelDisplayLayout.NONE;
        return PanelDisplayLayout.fromName(state.properties().getOrDefault("displays",
                state.properties().get(PROP_DISPLAY_MOUNT)));
    }

    public static boolean hasMountedPassengerDisplay(BlockStateData state) {
        return displayLayout(state) != PanelDisplayLayout.NONE;
    }

    /**
     * Evaluates a static plain-panel -> legacy-sign conversion matching {@code PanelConversion.java:29-75} verbatim:
     * <ul>
     *   <li>Bottom plain + {@link ConversionTool#COLORED_BRUSH} -> {@link #TRAIN_BOTTOM_PANEL_BLOCK} (consumes brush durability);</li>
     *   <li>Bottom plain + {@link ConversionTool#LACQUERED_BOARD} -> {@link #LAQUERED_BOARD_BLOCK} (consumes 1 {@code laquered_board_item});</li>
     *   <li>Upper plain + {@link ConversionTool#STICKER} -> {@link #TRAIN_NO_BLOCK} (consumes 1 {@code sticker_item});</li>
     *   <li>Slab plain + {@link ConversionTool#COLORED_BRUSH} -> {@link #TRAIN_SPEED_BLOCK} (consumes brush durability).</li>
     * </ul>
     * Refuses with {@link ConversionStatus#BLOCKED_BY_MOUNTED_DISPLAY} if the source panel hosts an
     * electronic display (replacing the block would otherwise discard the display host and number).
     */
    public static ConversionResult evaluateConversion(BlockStateData sourceState, ConversionTool tool) {
        if (sourceState == null || sourceState.isAir() || tool == null) {
            return ConversionResult.NOT_APPLICABLE;
        }
        BlockId srcId = sourceState.blockId();

        // 1. Bottom panel conversions (ColoredBrush -> TrainPanelBlock, LacqueredBoard -> LacqueredBoardBlock)
        PanelTypes bottomType = BOTTOM_BY_BLOCK.get(srcId);
        if (bottomType != null && (tool == ConversionTool.COLORED_BRUSH || tool == ConversionTool.LACQUERED_BOARD)) {
            if (hasMountedPassengerDisplay(sourceState)) {
                return ConversionResult.BLOCKED_BY_MOUNTED_DISPLAY;
            }
            boolean isBrush = tool == ConversionTool.COLORED_BRUSH;
            BlockId targetId = isBrush ? TRAIN_BOTTOM_PANEL_BLOCK : LAQUERED_BOARD_BLOCK;
            Map<String, String> props = preservePlacement(sourceState.properties(), BOTTOM_CONVERTED_KEEP_PROPS);
            props.put(PROP_TYPE, bottomType.serializedName());
            props.put(PROP_OPEN, "false");
            SignageCellData initialPayload = isBrush
                    ? new SignageCellData.CarriageTypeSign(
                            SignageCellData.CarriageTypeSign.DEFAULT_FIELDS,
                            bottomType.defaultSignColor())
                    : SignageCellData.LacqueredBoard.DEFAULT;
            BlockStateData target = new BlockStateData(targetId, props, Optional.of(initialPayload));
            return ConversionResult.ready(new ConversionPlan(
                    target,
                    isBrush,
                    isBrush ? Optional.empty() : Optional.of(ITEM_LACQUERED_BOARD)));
        }

        // 2. Upper panel conversion (Sticker -> TrainNoBlock)
        UpperPanelTypes upperType = UPPER_BY_BLOCK.get(srcId);
        if (upperType != null && tool == ConversionTool.STICKER) {
            if (hasMountedPassengerDisplay(sourceState)) {
                return ConversionResult.BLOCKED_BY_MOUNTED_DISPLAY;
            }
            Map<String, String> props = preservePlacement(sourceState.properties(), UPPER_CONVERTED_KEEP_PROPS);
            props.put(PROP_TYPE, upperType.serializedName());
            BlockStateData target = new BlockStateData(
                    TRAIN_NO_BLOCK, props, Optional.of(SignageCellData.CarriageNoSign.DEFAULT));
            return ConversionResult.ready(new ConversionPlan(target, false, Optional.of(ITEM_STICKER)));
        }

        // 3. Slab panel conversion (ColoredBrush -> TrainSpeedSignBlock)
        SlabTypes slabType = SLAB_BY_BLOCK.get(srcId);
        if (slabType != null && tool == ConversionTool.COLORED_BRUSH) {
            if (hasMountedPassengerDisplay(sourceState)) {
                return ConversionResult.BLOCKED_BY_MOUNTED_DISPLAY;
            }
            Map<String, String> props = preservePlacement(sourceState.properties(), SLAB_CONVERTED_KEEP_PROPS);
            props.put(PROP_TYPE, slabType.serializedName());
            BlockStateData target = new BlockStateData(
                    TRAIN_SPEED_BLOCK, props, Optional.of(SignageCellData.TrainSpeedSign.DEFAULT));
            return ConversionResult.ready(new ConversionPlan(target, true, Optional.empty()));
        }

        return ConversionResult.NOT_APPLICABLE;
    }

    /** Convenience wrapper returning only the {@link ConversionPlan} when status is {@link ConversionStatus#READY}. */
    public static Optional<ConversionPlan> planConversion(BlockStateData sourceState, ConversionTool tool) {
        return evaluateConversion(sourceState, tool).plan();
    }

    /**
     * Plans a White Brush reversion of a legacy converted sign block back to its original plain panel
     * (matching {@code PanelAttachmentRemoval.java:87-94, 135-146} verbatim):
     * <ul>
     *   <li>{@code train_bottom_panel_block} -> plain bottom panel, recovers nothing (painted with brush);</li>
     *   <li>{@code laquered_board_block} -> plain bottom panel, recovers {@code hexie:laquered_board_item};</li>
     *   <li>{@code train_no_block} -> plain upper panel, recovers {@code hexie:sticker_item};</li>
     *   <li>{@code train_speed_block} -> plain slab panel, recovers nothing (painted with brush).</li>
     * </ul>
     */
    public static Optional<RevertPlan> planRevert(BlockStateData convertedState) {
        if (convertedState == null || convertedState.isAir()) {
            return Optional.empty();
        }
        BlockId srcId = convertedState.blockId();
        String typeProp = convertedState.properties().get(PROP_TYPE);

        if (TRAIN_BOTTOM_PANEL_BLOCK.equals(srcId)) {
            PanelTypes type = PanelTypes.fromName(typeProp, PanelTypes.P25B);
            BlockId plainId = matchBottomType(type);
            Map<String, String> props = preservePlacement(convertedState.properties(), BOTTOM_CONVERTED_KEEP_PROPS);
            return Optional.of(new RevertPlan(new BlockStateData(plainId, props, Optional.empty()), Optional.empty()));
        }
        if (LAQUERED_BOARD_BLOCK.equals(srcId)) {
            PanelTypes type = PanelTypes.fromName(typeProp, PanelTypes.P25B);
            BlockId plainId = matchBottomType(type);
            Map<String, String> props = preservePlacement(convertedState.properties(), BOTTOM_CONVERTED_KEEP_PROPS);
            return Optional.of(new RevertPlan(
                    new BlockStateData(plainId, props, Optional.empty()),
                    Optional.of(ITEM_LACQUERED_BOARD)));
        }
        if (TRAIN_NO_BLOCK.equals(srcId)) {
            UpperPanelTypes type = UpperPanelTypes.fromName(typeProp, UpperPanelTypes.P25BA);
            BlockId plainId = matchUpperType(type);
            Map<String, String> props = preservePlacement(convertedState.properties(), UPPER_CONVERTED_KEEP_PROPS);
            return Optional.of(new RevertPlan(
                    new BlockStateData(plainId, props, Optional.empty()),
                    Optional.of(ITEM_STICKER)));
        }
        if (TRAIN_SPEED_BLOCK.equals(srcId)) {
            SlabTypes type = SlabTypes.fromName(typeProp, SlabTypes.S25M);
            BlockId plainId = matchSlabType(type);
            Map<String, String> props = preservePlacement(convertedState.properties(), SLAB_CONVERTED_KEEP_PROPS);
            return Optional.of(new RevertPlan(new BlockStateData(plainId, props, Optional.empty()), Optional.empty()));
        }
        return Optional.empty();
    }

    /**
     * Copies all placement properties from {@code sourceProperties} whose keys belong to {@code allowedKeys}
     * (never copying {@code "type"}), matching {@code PanelConversion.preservePlacement}.
     */
    public static Map<String, String> preservePlacement(
            Map<String, String> sourceProperties, Set<String> allowedKeys) {
        Map<String, String> out = new LinkedHashMap<>();
        if (sourceProperties == null || allowedKeys == null) {
            return out;
        }
        for (Map.Entry<String, String> entry : sourceProperties.entrySet()) {
            String key = entry.getKey();
            if (!PROP_TYPE.equals(key) && allowedKeys.contains(key)) {
                out.put(key, entry.getValue());
            }
        }
        return out;
    }

    /**
     * Copies all properties from {@code sourceProperties} except {@code "type"} into {@code targetDefaults}
     * for keys already defined in {@code targetDefaults} (pure-Java equivalent of
     * {@code PanelConversion.preservePlacement(BlockState, BlockState)}).
     */
    public static BlockStateData preservePlacement(
            BlockStateData sourceState, BlockId targetBlockId, Map<String, String> targetDefaults) {
        Objects.requireNonNull(targetBlockId, "targetBlockId");
        Map<String, String> out = targetDefaults == null ? new LinkedHashMap<>() : new LinkedHashMap<>(targetDefaults);
        if (sourceState != null) {
            for (Map.Entry<String, String> entry : sourceState.properties().entrySet()) {
                String key = entry.getKey();
                if (!PROP_TYPE.equals(key) && out.containsKey(key)) {
                    out.put(key, entry.getValue());
                }
            }
        }
        return new BlockStateData(targetBlockId, out, Optional.empty());
    }
}
