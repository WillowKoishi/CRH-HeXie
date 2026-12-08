package willow.train.hexie.mc.neoforge1211.signage;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.signage.PanelAttachmentPicker;
import willow.train.hexie.signage.SignagePanelEnums;

/**
 * Horizontal installation cell relative to the panel root, viewed from the painted exterior.
 * Delegates enum semantics, column projection, validity, and mirroring to {@code :core}
 * {@link SignagePanelEnums.PanelDisplayColumnKind} and {@link PanelAttachmentPicker}.
 */
public enum PanelDisplayColumn implements StringRepresentable {
    ROOT(SignagePanelEnums.PanelDisplayColumnKind.ROOT),
    NEGATIVE(SignagePanelEnums.PanelDisplayColumnKind.NEGATIVE),
    POSITIVE(SignagePanelEnums.PanelDisplayColumnKind.POSITIVE);

    public static final EnumProperty<PanelDisplayColumn> PROPERTY =
            EnumProperty.create("display_column", PanelDisplayColumn.class);

    private static final PanelDisplayColumn[] VALUES = values();
    private static final Cell ZERO_CELL = new Cell(0, 0, 0);

    private final SignagePanelEnums.PanelDisplayColumnKind core;

    PanelDisplayColumn(SignagePanelEnums.PanelDisplayColumnKind core) {
        this.core = core;
    }

    public SignagePanelEnums.PanelDisplayColumnKind core() {
        return core;
    }

    @Override
    public String getSerializedName() {
        return core.serializedName();
    }

    public int offset() {
        return core.offset();
    }

    public static PanelDisplayColumn fromCore(SignagePanelEnums.PanelDisplayColumnKind kind) {
        return kind == null ? ROOT : VALUES[kind.ordinal()];
    }

    public static PanelDisplayColumn get(BlockState state) {
        return state.hasProperty(PROPERTY) ? state.getValue(PROPERTY) : ROOT;
    }

    /** Upper and lower members share a column; height never changes the installation row. */
    public static PanelDisplayColumn fromClick(BlockState state, BlockPos root, BlockPos clicked) {
        if (!state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) return null;
        return PanelAttachmentPicker.displayColumnFromClick(
                        NeoForgeLevelBlockSpace.toFace(state.getValue(BlockStateProperties.HORIZONTAL_FACING)),
                        NeoForgeLevelBlockSpace.toCell(root),
                        NeoForgeLevelBlockSpace.toCell(clicked))
                .map(PanelDisplayColumn::fromCore)
                .orElse(null);
    }

    public static boolean isValid(BlockState state) {
        if (!PassengerDisplayPanel.supports(state.getBlock())
                || !(state.getBlock() instanceof PartStructure part)
                || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return false;
        }
        List<Cell> occupied = part.partCells(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, state)
                .keySet().stream()
                .map(NeoForgeLevelBlockSpace::toCell)
                .toList();
        return PanelAttachmentPicker.isDisplayColumnValid(
                NeoForgeLevelBlockSpace.toFace(state.getValue(BlockStateProperties.HORIZONTAL_FACING)),
                ZERO_CELL,
                get(state).core(),
                occupied);
    }

    /** A horizontal reflection reverses exterior-right; rotations already rotate FACING. */
    public static BlockState mirror(BlockState state, Mirror mirror) {
        if (mirror == Mirror.NONE || !state.hasProperty(PROPERTY)) return state;
        return state.setValue(PROPERTY, fromCore(get(state).core.mirrored()));
    }
}
