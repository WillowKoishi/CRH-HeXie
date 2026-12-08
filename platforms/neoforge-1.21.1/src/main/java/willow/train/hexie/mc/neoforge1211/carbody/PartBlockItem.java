package willow.train.hexie.mc.neoforge1211.carbody;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Multi-block {@link BlockItem} for every Z7/Z11 block implementing {@link PartStructure}.
 * Performs loaded-area conflict preflight in {@link #canPlace} and installs all declared cells
 * atomically via {@link PartInstallation#install} with full BE-NBT rollback on any failure.
 */
public class PartBlockItem extends BlockItem implements PanelExtensionBridge.MultiBlockPartItem {
    public PartBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult placeAtRoot(BlockPlaceContext context, BlockPos root, BlockState state) {
        return place(new RootContext(context, root, LegacyPartLayout.placed(state)));
    }

    public InteractionResult placeAtRoot(BlockPlaceContext context, BlockPos root, Direction facing) {
        BlockState def = getBlock().defaultBlockState();
        if (def.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            def = def.setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
        }
        return placeAtRoot(context, root, def);
    }

    @Override
    public boolean canFit(BlockPlaceContext context, BlockPos root, BlockState state) {
        if (!(getBlock() instanceof PartStructure part)) return true;
        return PartInstallation.available(
                context.getLevel(),
                part.partCells(context.getLevel(), root, LegacyPartLayout.placed(state)),
                pos -> false,
                pos -> context.getPlayer() == null
                        || context.getPlayer().mayUseItemAt(pos, context.getClickedFace(), context.getItemInHand()));
    }

    @Override
    protected BlockState getPlacementState(BlockPlaceContext context) {
        BlockState state = context instanceof RootContext root ? root.state : super.getPlacementState(context);
        if (state == null) return null;
        state = LegacyPartLayout.placed(state);
        return canPlace(context, state) ? state : null;
    }

    @Override
    protected boolean canPlace(BlockPlaceContext context, BlockState state) {
        return super.canPlace(context, state) && canFit(context, context.getClickedPos(), state);
    }

    @Override
    protected boolean placeBlock(BlockPlaceContext context, BlockState state) {
        if (!(getBlock() instanceof PartStructure part)) {
            return super.placeBlock(context, state);
        }
        return PartInstallation.install(
                context.getLevel(),
                part.partCells(context.getLevel(), context.getClickedPos(), state),
                pos -> false,
                pos -> context.getPlayer() == null
                        || context.getPlayer().mayUseItemAt(pos, context.getClickedFace(), context.getItemInHand()));
    }

    private static final class RootContext extends BlockPlaceContext {
        private final BlockPos root;
        private final BlockState state;

        RootContext(BlockPlaceContext context, BlockPos root, BlockState state) {
            super(context.getLevel(), context.getPlayer(), context.getHand(), context.getItemInHand(),
                    new BlockHitResult(Vec3.atCenterOf(root), context.getClickedFace(), root, false));
            this.root = root;
            this.state = state;
        }

        @Override
        public BlockPos getClickedPos() {
            return root;
        }

        @Override
        public Direction getHorizontalDirection() {
            return state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                    ? state.getValue(BlockStateProperties.HORIZONTAL_FACING)
                    : super.getHorizontalDirection();
        }

        @Override
        public boolean canPlace() {
            return getLevel().getBlockState(root).canBeReplaced(this);
        }
    }
}
