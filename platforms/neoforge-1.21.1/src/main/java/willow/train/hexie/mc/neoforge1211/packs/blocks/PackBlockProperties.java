package willow.train.hexie.mc.neoforge1211.packs.blocks;

import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.Fluids;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.mc.neoforge1211.carbody.LegacyPartLayout;
import willow.train.hexie.mc.neoforge1211.carbody.SideMirrorBlockBase;

/**
 * Shared blockstate properties and verbatim horizontal hinge/half placement heuristics for all
 * rolling-stock pack block families ({@code packs/blocks/*}).
 */
public final class PackBlockProperties {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<Direction.Axis> HORIZONTAL_AXIS = BlockStateProperties.HORIZONTAL_AXIS;
    public static final EnumProperty<DoorHingeSide> HINGE = BlockStateProperties.DOOR_HINGE;
    public static final EnumProperty<Half> HALF = BlockStateProperties.HALF;
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    public static final BooleanProperty OCCUPIED = LegacyPartLayout.OCCUPIED;

    public static final IntegerProperty PART_16 = IntegerProperty.create("part", 0, 15);
    public static final IntegerProperty PART_6 = IntegerProperty.create("part", 0, HeadLayoutMath.HEAD6_PARTS - 1);
    public static final IntegerProperty PART_45 = IntegerProperty.create("part", 0, HeadLayoutMath.HEAD45_PARTS - 1);

    public static final IntegerProperty TYPE_2 = IntegerProperty.create("type", 0, 1);
    public static final IntegerProperty TYPE_3 = IntegerProperty.create("type", 0, 2);

    private PackBlockProperties() {}

    /** Verbatim horizontal left/right hinge placement heuristic from {@code SideMirrorBlockBase.getHinge}. */
    public static DoorHingeSide computeHinge(BlockPlaceContext context) {
        return SideMirrorBlockBase.getHinge(context);
    }

    /**
     * Verbatim horizontal half-as-hinge placement heuristic from original {@code CarriagePlacement}
     * ({@code ForVehicleWindowBlock}, {@code ForTrain25GLadderBlock}, {@code ForTrain25BGEndFaceBlock}):
     * {@link Half#BOTTOM} aligns with {@link DoorHingeSide#LEFT}, {@link Half#TOP} with {@link DoorHingeSide#RIGHT}.
     */
    public static Half computeHorizontalHalf(BlockPlaceContext context) {
        return SideMirrorBlockBase.getHinge(context) == DoorHingeSide.LEFT ? Half.BOTTOM : Half.TOP;
    }

    /** Returns {@code true} if the target placement cell currently holds source water. */
    public static boolean isWaterloggedAt(BlockPlaceContext context) {
        return context.getLevel().getFluidState(context.getClickedPos()).getType() == Fluids.WATER;
    }
}
