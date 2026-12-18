package willow.train.hexie.mc.neoforge1211.packs.blocks;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import willow.train.hexie.mc.neoforge1211.base.InteractionResults;
import willow.train.hexie.mc.neoforge1211.carbody.HorizontalBlockBase;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.neoforge1211.signage.PanelConversion;
import willow.train.hexie.mc.neoforge1211.signage.PanelConversionRegistry;

/**
 * Shared pack horizontal block base extending {@link HorizontalBlockBase} with:
 * <ul>
 *   <li>Coplanar panel/roof/floor/skirt extension via {@link PanelExtensionBridge} (delegating to
 *       {@code :core} {@code PanelExtensionService} and {@code PartCatalog});</li>
 *   <li>Pack-local {@code LegacyPartLayout} multi-cell occupancy and {@code HexieWrenchable} rotation;</li>
 *   <li>Automatic Z8 {@link PanelConversion} dispatch for registered 25-series and CR200J bottom, upper,
 *       and top-slab panels (preserving {@code FACING}, {@code HINGE}, and display-mount guards).</li>
 * </ul>
 */
public class ExtendableHorizontalBlock extends HorizontalBlockBase {
    public ExtendableHorizontalBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    /**
     * Evaluates legacy panel-to-editable-sign conversions ({@code bottom} with Colored Brush or Lacquered Board,
     * {@code upper} with Sticker, {@code slab} with Colored Brush) when this block is registered in
     * {@link PanelConversionRegistry}.
     */
    protected InteractionResult tryPanelConversion(BlockState state, Level level, BlockPos pos,
                                                   Player player, InteractionHand hand, BlockHitResult hit) {
        if (PanelConversionRegistry.canTransformBottom(this)) {
            return PanelConversion.bottom(level, pos, state, player, hand, hit);
        }
        if (PanelConversionRegistry.canTransformUpper(this)) {
            return PanelConversion.upper(level, pos, state, player, hand, hit);
        }
        if (PanelConversionRegistry.canTransformSlab(this)) {
            return PanelConversion.slab(level, pos, state, player, hand, hit);
        }
        return InteractionResult.PASS;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        ItemInteractionResult ext = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
        if (ext != null) {
            return ext;
        }
        return usePanelItem(state, level, pos, player, hand, hit);
    }

    /** Only called for a nonempty hand after panel extension has declined the click. */
    protected ItemInteractionResult usePanelItem(BlockState state, Level level, BlockPos pos,
                                                 Player player, InteractionHand hand, BlockHitResult hit) {
        InteractionResult converted = tryPanelConversion(state, level, pos, player, hand, hit);
        if (converted != InteractionResult.PASS) {
            return InteractionResults.toItemResult(converted);
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }
}
